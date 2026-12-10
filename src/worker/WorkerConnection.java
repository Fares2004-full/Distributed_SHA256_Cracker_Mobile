package worker;

import com.cracker.engine.SearchResult;
import common.Assignment;
import common.AssignmentResult;
import common.ComputationStatus;
import common.MessageCodec;
import common.MessageType;
import networking.Connection;
import networking.MessageListener;
import networking.TcpClient;
import worker.health.HealthScheduler;
import worker.registration.RegistrationGateway;
import worker.registration.RegistrationResult;
import worker.task.TaskTransport;

import java.io.EOFException;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class WorkerConnection implements RegistrationGateway, TaskTransport<Assignment, SearchResult>,
        MessageListener, AutoCloseable {
    private final MessageCodec codec = new MessageCodec();
    // The TCP reader supplies the worker ID to the thread waiting in register().
    private final CompletableFuture<Long> registrationReply = new CompletableFuture<>();
    private final BlockingQueue<Optional<Assignment>> assignments = new ArrayBlockingQueue<>(1);
    private final CompletableFuture<MessageType> stopSignal = new CompletableFuture<>();
    private final AtomicBoolean cancelSearch = new AtomicBoolean();
    private final HealthScheduler heartbeatScheduler = HealthScheduler.defaultScheduler();
    private final TcpClient client;
    private final byte[] registerMessage;
    private final int timeoutMillis;
    private volatile long assignedWorkerId;

    public WorkerConnection(String host, int port, int threads, int timeoutMillis) {
        if (timeoutMillis <= 0) {
            throw new IllegalArgumentException("Registration timeout must be positive");
        }
        this.registerMessage = codec.encodeRegister(threads);
        this.timeoutMillis = timeoutMillis;
        this.client = new TcpClient(host, port, this, timeoutMillis);
    }

    @Override
    public synchronized RegistrationResult register() throws IOException, InterruptedException {
        if (registrationReply.isDone()) {
            throw new IllegalStateException("Registration requires a new connection");
        }
        try {
            client.start();
            client.send(registerMessage);
            assignedWorkerId = registrationReply.get(timeoutMillis, TimeUnit.MILLISECONDS);
            heartbeatScheduler.scheduleAtFixedRate(this::sendHeartbeat, Duration.ofSeconds(1));
        } catch (TimeoutException failure) {
            throw new IOException("Timed out waiting for REGISTERED", failure);
        } catch (ExecutionException failure) {
            throw new IOException("Coordinator did not complete registration", failure.getCause());
        } finally {
            if (assignedWorkerId == 0) {
                close();
            }
        }
        return RegistrationResult.acknowledged();
    }

    /** Returns the assigned ID, or zero before registration succeeds. */
    public long workerId() {
        return assignedWorkerId;
    }

    public AtomicBoolean cancellationFlag() {
        return cancelSearch;
    }

    @Override
    public Optional<Assignment> receiveTask() throws InterruptedException {
        if (stopSignal.isDone()) {
            return Optional.empty();
        }
        Optional<Assignment> assignment = assignments.take();
        return stopSignal.isDone() ? Optional.empty() : assignment;
    }

    @Override
    public void reportSuccess(Assignment task, SearchResult result) {
        if (cancelSearch.get()) {
            return;
        }
        ComputationStatus status = ComputationStatus.NOT_FOUND;
        if (result.found()) {
            status = ComputationStatus.FOUND;
        } else if (result.cancelled()) {
            status = ComputationStatus.CANCELED;
        }
        client.send(codec.encodeResult(new AssignmentResult(task.startInclusive(), task.attemptId(), status,
                result.hashesComputed(), result.elapsedNanos(), result.foundIndex(), result.password())));
    }

    @Override
    public void reportFailure(Assignment task, Exception error) {
        if (cancelSearch.get()) {
            return;
        }
        System.err.println("Assignment " + task.attemptId() + " failed: " + error.getMessage());
        client.send(codec.encodeResult(new AssignmentResult(task.startInclusive(), task.attemptId(),
                ComputationStatus.FAILED, 0, 0)));
    }

    @Override
    public void onMessage(Connection connection, byte[] payload) {
        try {
            if (!registrationReply.isDone()) {
                registrationReply.complete(codec.decodeRegistered(payload));
            } else if (codec.messageType(payload) == MessageType.ASSIGN) {
                if (!assignments.offer(Optional.of(codec.decodeAssign(payload)))) {
                    throw new IllegalArgumentException("Worker already has an assignment waiting");
                }
            } else {
                MessageType signal = codec.decodeStopSignal(payload);
                if (signal == MessageType.ABORT) {
                    cancelSearch.set(true);
                }
                if (stopSignal.complete(signal)) {
                    wakeTaskLoop();
                }
            }
        } catch (IllegalArgumentException failure) {
            failPendingMessages(failure);
            connection.stop();
        }
    }

    public MessageType awaitStopSignal() throws IOException, InterruptedException {
        try {
            return stopSignal.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException failure) {
            throw new IOException("Timed out waiting for a stop signal from the coordinator", failure);
        } catch (ExecutionException failure) {
            throw new IOException("Coordinator disconnected or sent an invalid reply before stopping the worker",
                    failure.getCause());
        }
    }

    @Override
    public void onDisconnect(Connection connection, IOException cause) {
        failPendingMessages(cause == null ? new EOFException("Coordinator disconnected") : cause);
    }

    @Override
    public void close() {
        failPendingMessages(new EOFException("Worker connection closed"));
        heartbeatScheduler.shutdown();
        client.stop();
    }

    private void failPendingMessages(Exception failure) {
        cancelSearch.set(true);
        registrationReply.completeExceptionally(failure);
        if (stopSignal.completeExceptionally(failure)) {
            wakeTaskLoop();
        }
    }

    private void wakeTaskLoop() {
        assignments.clear();
        assignments.offer(Optional.empty());
    }

    private void sendHeartbeat() {
        if (!stopSignal.isDone()) {
            try {
                client.send(codec.encodeHeartbeat());
            } catch (IllegalStateException failure) {
                failPendingMessages(failure);
            }
        }
    }
}
