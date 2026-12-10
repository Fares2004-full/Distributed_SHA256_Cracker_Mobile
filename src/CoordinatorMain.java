import com.cracker.engine.KeyspaceCodec;
import com.cracker.engine.Sha256Hasher;
import common.Assignment;
import common.AssignmentResult;
import common.ComputationStatus;
import coordinator.CoordinatorListener;
import coordinator.SearchJob;
import networking.TcpServer;

import java.io.IOException;
import java.net.BindException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

public class CoordinatorMain {
    private static final int RESULT_TIMEOUT_MILLIS = 120_000;
    private static final int DISCONNECT_TIMEOUT_MILLIS = 5_000;
    private static final String USAGE = "Usage: CoordinatorMain <port> [workers: 1 or 2]\n"
            + "   or: CoordinatorMain <port> <sha256> <alphabet> <length> <chunk-size>";

    public static void main(String[] args) {
        try {
            run(args);
        } catch (IllegalArgumentException | ArithmeticException failure) {
            System.err.println("Coordinator input error: " + failure.getMessage());
            System.err.println(USAGE);
            System.exit(2);
        } catch (BindException failure) {
            System.err.println("Coordinator could not listen on TCP port " + args[0] + " ("
                    + CommandLine.detail(failure) + "). Use a free port and pass it to the workers.");
            System.exit(1);
        } catch (TimeoutException failure) {
            System.err.println("Coordinator timed out waiting for the demo result. Check that the expected workers joined.");
            System.exit(1);
        } catch (IOException | ExecutionException failure) {
            System.err.println("Coordinator stopped: " + CommandLine.detail(failure));
            System.exit(1);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            System.err.println("Coordinator interrupted.");
            System.exit(130);
        }
    }

    private static void run(String[] args) throws IOException, ExecutionException, TimeoutException, InterruptedException {
        boolean customJob = args.length == 5;
        if (!customJob && args.length != 1 && args.length != 2) {
            throw new IllegalArgumentException("Expected a port and either a demo worker count or all four search settings");
        }
        int port = CommandLine.parsePort(args[0], 0);
        CoordinatorListener coordinator;
        if (customJob) {
            SearchJob job = new SearchJob(args[1], args[2], Integer.parseInt(args[3]), Long.parseLong(args[4]));
            coordinator = new CoordinatorListener(job);
        } else {
            int workers = args.length == 2 ? Integer.parseInt(args[1]) : 2;
            coordinator = new CoordinatorListener(demoAssignments(workers));
        }
        TcpServer server = new TcpServer(port, coordinator);
        try {
            server.start();
            System.out.printf("Coordinator listening on TCP port %d%n", server.localPort());
            List<AssignmentResult> results = customJob ? coordinator.awaitResults()
                    : coordinator.awaitResults(RESULT_TIMEOUT_MILLIS);
            if (customJob && results.isEmpty()) {
                System.out.println("status=NOT_FOUND");
            }
            for (AssignmentResult result : results) {
                printResult(result);
            }
            if (!coordinator.awaitWorkersDisconnect(DISCONNECT_TIMEOUT_MILLIS)) {
                throw new IOException("Workers did not close their connections before the stop deadline");
            }
        } finally {
            coordinator.close();
            server.stop();
        }
    }

    static List<Assignment> demoAssignments(int workers) {
        if (workers < 1 || workers > 2) {
            throw new IllegalArgumentException("This example supports one or two workers");
        }
        String alphabet = "ab";
        int length = 2;
        String hash = new Sha256Hasher().hash("bb".getBytes(StandardCharsets.US_ASCII));
        long end = KeyspaceCodec.computeKeyspaceSize(alphabet.length(), length);
        long middle = end / 2;
        if (workers == 1) {
            return List.of(new Assignment(7, middle, end, hash, alphabet, length));
        }
        return List.of(new Assignment(7, 0, middle, hash, alphabet, length),
                new Assignment(8, middle, end, hash, alphabet, length));
    }

    static void printResult(AssignmentResult result) {
        System.out.printf("chunk=%d attempt=%d status=%s%n", result.chunkId(), result.attemptId(), result.status());
        if (result.status() == ComputationStatus.FOUND) {
            System.out.printf("match=%s index=%d%n", result.match(), result.matchIndex());
        }
    }
}
