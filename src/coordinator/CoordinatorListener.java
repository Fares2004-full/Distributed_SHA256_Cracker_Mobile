package coordinator;

import com.cracker.engine.HashUtils;
import com.cracker.engine.KeyspaceCodec;
import com.cracker.engine.Sha256Hasher;
import common.Assignment;
import common.AssignmentResult;
import common.ComputationStatus;
import common.MessageCodec;
import common.MessageType;
import networking.Connection;
import networking.MessageListener;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class CoordinatorListener implements MessageListener, AutoCloseable {
    private static final long ABORT_BUDGET_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final long HEARTBEAT_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(4);
    private static final Duration DEFAULT_CHUNK_LEASE = Duration.ofSeconds(30);
    private final MessageCodec codec = new MessageCodec();
    private final Map<Connection, Worker> workers = new LinkedHashMap<>();
    private final ArrayDeque<Assignment> pendingAssignments;
    private final SearchJob searchJob;
    private final int assignmentCount;
    private final long chunkLeaseNanos;
    private final List<AssignmentResult> results = new ArrayList<>();
    private final CompletableFuture<List<AssignmentResult>> completed = new CompletableFuture<>();
    private final CountDownLatch workersDisconnected = new CountDownLatch(1);
    private final ScheduledExecutorService timeoutMonitor = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "coordinator-timeout-monitor");
        thread.setDaemon(true);
        return thread;
    });
    private long nextWorkerId = 1;
    private long lastAttemptId;
    private volatile Long abortSentAtNanos;
    private long workersStoppedAtNanos;

    public CoordinatorListener() {
        this(List.of());
    }

    public CoordinatorListener(List<Assignment> assignments) {
        this(assignments, DEFAULT_CHUNK_LEASE);
    }

    public CoordinatorListener(List<Assignment> assignments, Duration chunkLease) {
        this(assignments, null, chunkLease);
    }

    public CoordinatorListener(SearchJob searchJob) {
        this(List.of(), Objects.requireNonNull(searchJob), DEFAULT_CHUNK_LEASE);
    }

    private CoordinatorListener(List<Assignment> assignments, SearchJob searchJob, Duration chunkLease) {
        this.chunkLeaseNanos = chunkLease.toNanos();
        if (chunkLeaseNanos <= 0) {
            throw new IllegalArgumentException("Chunk lease must be positive");
        }
        this.pendingAssignments = new ArrayDeque<>(assignments);
        this.searchJob = searchJob;
        this.assignmentCount = pendingAssignments.size();
        this.lastAttemptId = assignments.stream().mapToLong(Assignment::attemptId).max().orElse(0);
        if (searchJob != null || assignmentCount > 0) {
            timeoutMonitor.scheduleAtFixedRate(this::checkWorkerTimeouts, 250, 250, TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public synchronized void onMessage(Connection connection, byte[] payload) {
        try {
            Worker worker = workers.get(connection);
            if (worker == null) {
                register(connection, payload);
            } else if (!completed.isDone()) {
                long now = System.nanoTime();
                if (chunkLeaseExpired(worker, now)) {
                    dropWorker(connection, "chunk lease expired");
                    assignPendingWork();
                } else if (codec.messageType(payload) == MessageType.HEARTBEAT) {
                    codec.decodeHeartbeat(payload);
                    worker.lastHeartbeatNanos = now;
                } else {
                    acceptResult(worker, codec.decodeResult(payload));
                }
            }
        } catch (IllegalArgumentException | IllegalStateException failure) {
            dropWorker(connection, failure.getMessage());
            assignPendingWork();
        }
    }

    private void register(Connection connection, byte[] payload) {
        codec.decodeRegister(payload);
        if (completed.isDone() || (assignmentCount > 0 && workers.size() >= assignmentCount)) {
            throw new IllegalStateException("No worker slot is available");
        }
        Worker worker = new Worker(nextWorkerId++);
        connection.send(codec.encodeRegistered(worker.id));
        workers.put(connection, worker);
        assignNext(connection, worker);
        assignPendingWork();
    }

    private void assignNext(Connection connection, Worker worker) {
        Assignment assignment = pendingAssignments.pollFirst();
        if (assignment == null) {
            if (searchJob == null || !searchJob.hasNextChunk()) {
                return;
            }
            lastAttemptId = Math.incrementExact(lastAttemptId);
            assignment = searchJob.nextChunk(lastAttemptId);
        }
        worker.assignment = assignment;
        try {
            connection.send(codec.encodeAssign(assignment));
            worker.assignmentStartedNanos = System.nanoTime();
            System.out.printf("Worker %d assigned [%d, %d), attempt=%d%n", worker.id, assignment.startInclusive(),
                    assignment.endExclusive(), assignment.attemptId());
        } catch (IllegalStateException failure) {
            dropWorker(connection, failure.getMessage());
        }
    }

    private void assignPendingWork() {
        // Reserve initial ranges until all expected workers have had a chance to register.
        if (completed.isDone() || (searchJob == null && nextWorkerId <= assignmentCount) || !hasPendingWork()) {
            return;
        }
        for (var entry : List.copyOf(workers.entrySet())) {
            if (entry.getValue().assignment == null) {
                assignNext(entry.getKey(), entry.getValue());
            }
        }
    }

    private boolean hasPendingWork() {
        return !pendingAssignments.isEmpty() || (searchJob != null && searchJob.hasNextChunk());
    }

    private void acceptResult(Worker worker, AssignmentResult reply) {
        Assignment assignment = worker.assignment;
        if (assignment == null
                || reply.chunkId() != assignment.startInclusive() || reply.attemptId() != assignment.attemptId()) {
            throw new IllegalArgumentException("RESULT does not match the active assignment");
        }
        boolean found = reply.status() == ComputationStatus.FOUND;
        if (found) {
            verifyMatch(assignment, reply);
        }
        if (reply.status() == ComputationStatus.NOT_FOUND
                && reply.hashesComputed() != assignment.endExclusive() - assignment.startInclusive()) {
            throw new IllegalArgumentException("NOT_FOUND must cover the entire assigned range");
        }
        worker.assignment = null;
        if (searchJob == null || found) {
            results.add(reply);
        } else if (reply.status() != ComputationStatus.NOT_FOUND) {
            completed.completeExceptionally(new IOException("Chunk " + reply.chunkId() + " ended with " + reply.status()));
            return;
        }

        boolean exhausted = searchJob == null ? results.size() == assignmentCount
                : !hasPendingWork() && workers.values().stream().noneMatch(active -> active.assignment != null);
        if (found || exhausted) {
            finishJob(found);
        } else {
            assignPendingWork();
        }
    }

    private void verifyMatch(Assignment assignment, AssignmentResult reply) {
        if (reply.matchIndex() >= assignment.endExclusive()) {
            throw new IllegalArgumentException("Match index is outside the assigned range");
        }
        KeyspaceCodec keyspace = new KeyspaceCodec(assignment.alphabet(), assignment.length());
        String candidate = keyspace.indexToString(reply.matchIndex());
        if (!candidate.equals(reply.match()) || !new Sha256Hasher().hashAndMatch(
                candidate.getBytes(StandardCharsets.US_ASCII), HashUtils.hexToBytes(assignment.targetHash()))) {
            throw new IllegalArgumentException("Reported match does not match the assignment");
        }
    }

    private void finishJob(boolean found) {
        pendingAssignments.clear();
        int aborted = 0;
        for (var entry : List.copyOf(workers.entrySet())) {
            Worker worker = entry.getValue();
            boolean abort = found && worker.assignment != null;
            worker.assignment = null;
            if (abort) {
                if (aborted == 0) {
                    abortSentAtNanos = System.nanoTime();
                }
                aborted++;
            }
            sendStopSignal(entry.getKey(), abort ? codec.encodeAbort() : codec.encodeShutdown());
        }
        if (aborted > 0) {
            System.out.printf("ABORT sent to %d worker(s)%n", aborted);
        }
        completed.complete(List.copyOf(results));
        recordWorkersStopped();
    }

    private void sendStopSignal(Connection worker, byte[] message) {
        try {
            worker.send(message);
        } catch (IllegalStateException failure) {
            dropWorker(worker, failure.getMessage());
        }
    }

    public List<AssignmentResult> awaitResults(int timeoutMillis)
            throws InterruptedException, ExecutionException, TimeoutException {
        return completed.get(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    public List<AssignmentResult> awaitResults() throws InterruptedException, ExecutionException {
        return completed.get();
    }

    public boolean awaitWorkersDisconnect(int timeoutMillis) throws InterruptedException {
        Long abortAt = abortSentAtNanos;
        long waitNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        if (abortAt != null) {
            waitNanos = Math.min(waitNanos, ABORT_BUDGET_NANOS - (System.nanoTime() - abortAt));
        }
        return workersDisconnected.await(waitNanos, TimeUnit.NANOSECONDS)
                && (abortAt == null || workersStoppedAtNanos - abortAt <= ABORT_BUDGET_NANOS);
    }

    @Override
    public synchronized void onDisconnect(Connection connection, IOException cause) {
        dropWorker(connection, "connection closed");
        assignPendingWork();
    }

    private synchronized void checkWorkerTimeouts() {
        if (completed.isDone()) {
            return;
        }
        long now = System.nanoTime();
        for (var entry : List.copyOf(workers.entrySet())) {
            Worker worker = entry.getValue();
            if (now - worker.lastHeartbeatNanos >= HEARTBEAT_TIMEOUT_NANOS) {
                dropWorker(entry.getKey(), "heartbeat timeout");
            } else if (chunkLeaseExpired(worker, now)) {
                dropWorker(entry.getKey(), "chunk lease expired");
            }
        }
        assignPendingWork();
    }

    private boolean chunkLeaseExpired(Worker worker, long now) {
        return worker.assignment != null && now - worker.assignmentStartedNanos >= chunkLeaseNanos;
    }

    private void dropWorker(Connection connection, String reason) {
        Worker worker = workers.remove(connection);
        connection.stop();
        if (worker != null && worker.assignment != null && !completed.isDone()) {
            if (lastAttemptId == Long.MAX_VALUE) {
                completed.completeExceptionally(new IllegalStateException("No assignment attempt IDs remain"));
                recordWorkersStopped();
                return;
            }
            Assignment lost = worker.assignment;
            Assignment retry = new Assignment(++lastAttemptId, lost.startInclusive(), lost.endExclusive(),
                    lost.targetHash(), lost.alphabet(), lost.length());
            pendingAssignments.addFirst(retry);
            System.out.printf("Worker %d lost (%s). Requeued [%d, %d), attempt=%d%n", worker.id, reason,
                    retry.startInclusive(), retry.endExclusive(), retry.attemptId());
        }
        recordWorkersStopped();
    }

    private void recordWorkersStopped() {
        if (completed.isDone() && workers.isEmpty() && workersDisconnected.getCount() > 0) {
            workersStoppedAtNanos = System.nanoTime();
            workersDisconnected.countDown();
            if (abortSentAtNanos != null) {
                System.out.printf("Workers disconnected %.1f ms after ABORT%n",
                        (workersStoppedAtNanos - abortSentAtNanos) / 1_000_000.0);
            }
        }
    }

    synchronized int registeredWorkerCount() {
        return workers.size();
    }

    @Override
    public void close() {
        timeoutMonitor.shutdownNow();
    }

    private static class Worker {
        private final long id;
        private long lastHeartbeatNanos = System.nanoTime();
        private long assignmentStartedNanos;
        private Assignment assignment;

        private Worker(long id) {
            this.id = id;
        }
    }
}
