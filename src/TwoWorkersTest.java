import com.cracker.engine.Sha256Hasher;
import common.Assignment;
import common.AssignmentResult;
import common.ComputationStatus;
import coordinator.CoordinatorListener;
import networking.TcpServer;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class TwoWorkersTest {
    public static void main(String[] args) throws Exception {
        String host = "127.0.0.1";
        String hash = new Sha256Hasher().hash("cc".getBytes(StandardCharsets.US_ASCII));
        CoordinatorListener coordinator = new CoordinatorListener(List.of(
                new Assignment(7, 0, 2, hash, "ab", 2), new Assignment(8, 2, 4, hash, "ab", 2)));
        TcpServer server = new TcpServer(0, InetAddress.getByName(host), coordinator);
        server.start();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Long> firstWorker = executor.submit(() -> WorkerMain.runAssignment(host, server.localPort()));
            Future<Long> secondWorker = executor.submit(() -> WorkerMain.runAssignment(host, server.localPort()));
            List<AssignmentResult> results = coordinator.awaitResults(2_000).stream()
                    .sorted(Comparator.comparingLong(AssignmentResult::chunkId)).toList();
            if (results.size() != 2) {
                throw new AssertionError("Expected both ranges to complete: " + results);
            }
            AssignmentResult first = results.get(0);
            AssignmentResult second = results.get(1);
            if (firstWorker.get(2, TimeUnit.SECONDS).equals(secondWorker.get(2, TimeUnit.SECONDS))
                    || first.chunkId() != 0 || first.attemptId() != 7
                    || first.status() != ComputationStatus.NOT_FOUND || first.hashesComputed() != 2
                    || second.chunkId() != 2 || second.attemptId() != 8 || second.status() != ComputationStatus.NOT_FOUND
                    || second.hashesComputed() != 2) {
                throw new AssertionError("Expected distinct assignments and their corresponding results: " + results);
            }
            if (!coordinator.awaitWorkersDisconnect(2_000)) {
                throw new AssertionError("Both workers should disconnect after their results are accepted");
            }
            System.out.println("Two-worker distribution and shutdown checks passed.");
        } finally {
            executor.shutdownNow();
            coordinator.close();
            server.stop();
        }
    }
}
