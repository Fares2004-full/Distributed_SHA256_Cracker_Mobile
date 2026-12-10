import com.cracker.engine.SearchResult;
import com.cracker.engine.Sha256Hasher;
import common.Assignment;
import common.AssignmentResult;
import common.ComputationStatus;
import common.MessageType;
import coordinator.CoordinatorListener;
import networking.TcpServer;
import worker.WorkerConnection;
import worker.registration.WorkerRegistration;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class AbortWorkersTest {
    public static void main(String[] args) throws Exception {
        String host = "127.0.0.1";
        String target = "b" + "a".repeat(29);
        String hash = new Sha256Hasher().hash(target.getBytes(StandardCharsets.US_ASCII));
        long matchIndex = 1L << 29;
        Assignment slow = new Assignment(7, 0, matchIndex, hash, "ab", target.length());
        Assignment fast = new Assignment(8, matchIndex, matchIndex + 1, hash, "ab", target.length());
        CoordinatorListener coordinator = new CoordinatorListener(List.of(slow, fast));
        TcpServer server = new TcpServer(0, InetAddress.getByName(host), coordinator);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        CountDownLatch searchStarted = new CountDownLatch(1);
        server.start();
        try {
            Future<SearchResult> canceledWorker = executor.submit(() -> {
                try (WorkerConnection worker = new WorkerConnection(host, server.localPort(), 2, 2_000)) {
                    new WorkerRegistration(worker).start();
                    Assignment task = worker.receiveTask().orElseThrow();
                    searchStarted.countDown();
                    SearchResult result = WorkerMain.search(task, worker.cancellationFlag(), 2);
                    worker.reportSuccess(task, result);
                    if (worker.awaitStopSignal() != MessageType.ABORT) {
                        throw new AssertionError("Expected the active worker to receive ABORT");
                    }
                    return result;
                }
            });
            if (!searchStarted.await(2, TimeUnit.SECONDS)) {
                throw new AssertionError("First worker did not start searching");
            }

            WorkerMain.runAssignment(host, server.localPort());
            List<AssignmentResult> results = coordinator.awaitResults(2_000);
            if (results.size() != 1 || results.get(0).status() != ComputationStatus.FOUND
                    || results.get(0).matchIndex() != matchIndex || !target.equals(results.get(0).match())) {
                throw new AssertionError("Expected the coordinator to finish with the match: " + results);
            }
            if (!coordinator.awaitWorkersDisconnect(1_000)) {
                throw new AssertionError("Workers did not disconnect within a second of ABORT");
            }
            SearchResult canceled = canceledWorker.get(1, TimeUnit.SECONDS);
            if (!canceled.cancelled() || canceled.hashesComputed() >= matchIndex) {
                throw new AssertionError("First worker did not stop its search early: " + canceled);
            }
            System.out.printf("ABORT test passed. Canceled worker checked %,d candidates before stopping.%n",
                    canceled.hashesComputed());
        } finally {
            executor.shutdownNow();
            coordinator.close();
            server.stop();
        }
    }
}
