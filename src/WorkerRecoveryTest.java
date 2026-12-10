import com.cracker.engine.Sha256Hasher;
import common.Assignment;
import common.AssignmentResult;
import common.ComputationStatus;
import common.MessageCodec;
import common.MessageType;
import coordinator.CoordinatorListener;
import networking.FrameCodec;
import networking.TcpServer;
import worker.WorkerConnection;
import worker.registration.WorkerRegistration;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class WorkerRecoveryTest {
    public static void main(String[] args) throws Exception {
        checkRecovery(Failure.DISCONNECTED);
        checkRecovery(Failure.SILENT);
        checkRecovery(Failure.STUCK);
        System.out.println("Reassignment passed for disconnect, missing heartbeats, and an expired chunk with heartbeats.");
    }

    private static void checkRecovery(Failure failure) throws Exception {
        String host = "127.0.0.1";
        String hash = new Sha256Hasher().hash("aa".getBytes(StandardCharsets.US_ASCII));
        Assignment first = new Assignment(7, 0, 2, hash, "ab", 2);
        Assignment second = new Assignment(8, 2, 4, hash, "ab", 2);
        Duration lease = failure == Failure.STUCK ? Duration.ofSeconds(2) : Duration.ofSeconds(30);
        CoordinatorListener coordinator = new CoordinatorListener(List.of(first, second), lease);
        TcpServer server = new TcpServer(0, InetAddress.getByName(host), coordinator);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        CountDownLatch secondWorkerReady = new CountDownLatch(1);
        server.start();
        try (Socket lost = new Socket(host, server.localPort())) {
            lost.setSoTimeout(2_000);
            MessageCodec codec = new MessageCodec();
            FrameCodec.writeFrame(lost.getOutputStream(), codec.encodeRegister(2));
            codec.decodeRegistered(FrameCodec.readFrame(lost.getInputStream()));
            Assignment original = codec.decodeAssign(FrameCodec.readFrame(lost.getInputStream()));
            FrameCodec.writeFrame(lost.getOutputStream(), codec.encodeHeartbeat());

            Future<Assignment> reassignment = executor.submit(() -> {
                try (WorkerConnection worker = new WorkerConnection(host, server.localPort(), 2, 2_000)) {
                    new WorkerRegistration(worker).start();
                    Assignment own = worker.receiveTask().orElseThrow();
                    if (!own.equals(second)) {
                        throw new AssertionError("Surviving worker should receive its own range first: " + own);
                    }
                    worker.reportSuccess(own, WorkerMain.search(own, worker.cancellationFlag(), 2));
                    secondWorkerReady.countDown();

                    Assignment retry = worker.receiveTask().orElseThrow();
                    worker.reportSuccess(retry, WorkerMain.search(retry, worker.cancellationFlag(), 2));
                    if (worker.awaitStopSignal() != MessageType.SHUTDOWN) {
                        throw new AssertionError("Surviving worker should finish normally");
                    }
                    return retry;
                }
            });
            if (!secondWorkerReady.await(2, TimeUnit.SECONDS)) {
                throw new AssertionError("Second worker did not finish its first range");
            }
            if (failure == Failure.DISCONNECTED) {
                lost.close();
            } else if (failure == Failure.STUCK) {
                sendHeartbeatsUntilClosed(lost, codec);
            }

            List<AssignmentResult> results = coordinator.awaitResults(7_000);
            Assignment retry = reassignment.get(2, TimeUnit.SECONDS);
            Assignment expectedRetry = new Assignment(9, first.startInclusive(), first.endExclusive(), hash, "ab", 2);
            if (!original.equals(first) || !retry.equals(expectedRetry)
                    || results.size() != 2 || results.get(1).status() != ComputationStatus.FOUND
                    || results.get(1).attemptId() != retry.attemptId() || !"aa".equals(results.get(1).match())) {
                throw new AssertionError("Expected the original range to finish with a new attempt: " + results);
            }
            if (!coordinator.awaitWorkersDisconnect(2_000)) {
                throw new AssertionError("Surviving worker did not disconnect after completion");
            }
        } finally {
            executor.shutdownNow();
            coordinator.close();
            server.stop();
        }
    }

    private static void sendHeartbeatsUntilClosed(Socket worker, MessageCodec codec) throws IOException {
        worker.setSoTimeout(200);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(3_500);
        int pulses = 0;
        boolean closed = false;
        while (System.nanoTime() < deadline) {
            try {
                FrameCodec.writeFrame(worker.getOutputStream(), codec.encodeHeartbeat());
                pulses++;
                if (worker.getInputStream().read() != -1) {
                    throw new AssertionError("Expected the expired worker's connection to close");
                }
                closed = true;
                break;
            } catch (SocketTimeoutException waiting) {
                // The connection remains open. Send another heartbeat.
            } catch (SocketException disconnected) {
                closed = true;
                break;
            }
        }
        if (!closed || pulses < 2) {
            throw new AssertionError("Expected the chunk lease to expire while the worker was sending heartbeats");
        }
    }

    private enum Failure { DISCONNECTED, SILENT, STUCK }
}
