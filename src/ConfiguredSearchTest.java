import com.cracker.engine.KeyspaceCodec;
import com.cracker.engine.Sha256Hasher;
import common.AssignmentResult;
import common.ComputationStatus;
import coordinator.CoordinatorListener;
import coordinator.SearchJob;
import networking.TcpServer;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class ConfiguredSearchTest {
    public static void main(String[] args) throws Exception {
        String lowerBound = "ed968e840d10d2d313a870bc131a4e2c311d7ad09bdf32b3418147221f51a6e2";
        List<AssignmentResult> lower = runJob(new SearchJob(lowerBound, KeyspaceCodec.DEFAULT_CHARSET, 5, 1_000_000));
        checkMatch(lower, "aaaaa", 0, 0, 1);

        Sha256Hasher hasher = new Sha256Hasher();
        String lastHash = hasher.hash("cc".getBytes(StandardCharsets.US_ASCII));
        List<AssignmentResult> upper = runJob(new SearchJob(lastHash, "abc", 2, 4));
        checkMatch(upper, "cc", 8, 8, 3);

        if (!runJob(new SearchJob("0".repeat(64), "abc", 2, 4)).isEmpty()) {
            throw new AssertionError("Expected the search to exhaust all chunks without a match");
        }
        System.out.println("Configured search checks passed for the PDF lower bound, a partial final chunk, and exhaustion.");
    }

    private static List<AssignmentResult> runJob(SearchJob job) throws Exception {
        String host = "127.0.0.1";
        try (CoordinatorListener coordinator = new CoordinatorListener(job)) {
            TcpServer server = new TcpServer(0, InetAddress.getByName(host), coordinator);
            server.start();
            try {
                WorkerMain.runAssignment(host, server.localPort());
                return coordinator.awaitResults(2_000);
            } finally {
                server.stop();
            }
        }
    }

    private static void checkMatch(List<AssignmentResult> results, String match, long index, long chunkId, long attemptId) {
        if (results.size() != 1) {
            throw new AssertionError("Expected one match: " + results);
        }
        AssignmentResult result = results.get(0);
        if (result.status() != ComputationStatus.FOUND || !match.equals(result.match())
                || result.matchIndex() != index || result.chunkId() != chunkId || result.attemptId() != attemptId) {
            throw new AssertionError("Unexpected match: " + result);
        }
    }
}
