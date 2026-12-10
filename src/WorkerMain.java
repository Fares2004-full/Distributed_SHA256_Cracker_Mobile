import com.cracker.engine.HashUtils;
import com.cracker.engine.KeyspaceCodec;
import com.cracker.engine.ParallelCracker;
import com.cracker.engine.SearchResult;
import common.Assignment;
import common.MessageType;
import common.ProcessorCount;
import worker.WorkerConnection;
import worker.registration.WorkerRegistration;
import worker.registration.WorkerRegistrationException;
import worker.task.TaskProcessingOutcome;
import worker.task.WorkerTaskProcessor;
import worker.task.WorkerTaskProcessingException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.atomic.AtomicBoolean;

public class WorkerMain {
    private static final int TIMEOUT_MILLIS = 5_000;
    private static final String USAGE = "Usage: WorkerMain <coordinator-ip> <port> [threads]";

    public static void main(String[] args) {
        try {
            run(args);
        } catch (IllegalArgumentException failure) {
            System.err.println("Worker input error: " + failure.getMessage());
            System.err.println(USAGE);
            System.exit(2);
        } catch (IOException | InterruptedException | WorkerRegistrationException | WorkerTaskProcessingException failure) {
            if (Thread.currentThread().isInterrupted() || CommandLine.rootCause(failure) instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                System.err.println("Worker interrupted.");
                System.exit(130);
            } else {
                System.err.println(connectionError(args[0], args[1], failure));
                System.exit(1);
            }
        }
    }

    private static void run(String[] args) throws IOException, InterruptedException {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException("Expected a coordinator address, port, and optional thread count");
        }
        if (args[0].isBlank()) {
            throw new IllegalArgumentException("Coordinator address must not be blank");
        }
        int port = CommandLine.parsePort(args[1], 1);
        int threads;
        if (args.length == 3) {
            threads = Integer.parseInt(args[2]);
            if (threads <= 0) {
                throw new IllegalArgumentException("Thread count must be positive");
            }
            System.out.printf("Worker threads: %d (configured)%n", threads);
        } else {
            ProcessorCount cores = ProcessorCount.detect();
            threads = cores.threads();
            System.out.printf("Worker threads: %d (%s)%n", threads,
                    cores.physical() ? "available physical cores" : "JVM fallback; physical core count unavailable");
        }
        runAssignment(args[0], port, threads);
    }

    static String connectionError(String host, String port, Exception failure) {
        Throwable cause = CommandLine.rootCause(failure);
        String endpoint = host + " on TCP port " + port;
        if (cause instanceof NoRouteToHostException) {
            return "Worker cannot reach " + endpoint + " (no route to host). Check the coordinator's LAN IP "
                    + "and network connection. Use 127.0.0.1 when both programs run on this device.";
        }
        if (cause instanceof UnknownHostException) {
            return "Worker cannot resolve " + host + ". Use the coordinator's actual LAN IP or hostname.";
        }
        String detail = CommandLine.detail(failure);
        if (cause instanceof ConnectException || cause instanceof SocketTimeoutException) {
            return "Worker could not connect to " + endpoint + " (" + detail + "). "
                    + "Start CoordinatorMain on that port and check its firewall.";
        }
        return "Worker stopped while talking to " + endpoint + ": " + detail;
    }

    static long runAssignment(String host, int port) throws IOException, InterruptedException {
        return runAssignment(host, port, ProcessorCount.detect().threads());
    }

    static long runAssignment(String host, int port, int threads) throws IOException, InterruptedException {
        try (WorkerConnection worker = new WorkerConnection(host, port, threads, TIMEOUT_MILLIS)) {
            new WorkerRegistration(worker).start();
            WorkerTaskProcessor<Assignment, SearchResult> processor = new WorkerTaskProcessor<>(
                    assignment -> search(assignment, worker.cancellationFlag(), threads), worker);
            while (processor.processNext() != TaskProcessingOutcome.NO_TASK) {
                // Stay available for a reassignment while the job is still running.
            }
            MessageType signal = worker.awaitStopSignal();
            System.out.println("Worker " + worker.workerId() + (signal == MessageType.ABORT
                    ? ": stopped after ABORT" : ": coordinator received RESULT"));
            return worker.workerId();
        }
    }

    static SearchResult search(Assignment assignment, AtomicBoolean cancelSearch, int threads) {
        if (cancelSearch.get()) {
            return SearchResult.cancelled(0, 0);
        }
        KeyspaceCodec keyspace = new KeyspaceCodec(assignment.alphabet(), assignment.length());
        byte[] target = HashUtils.hexToBytes(assignment.targetHash());
        try (ParallelCracker engine = new ParallelCracker(keyspace, threads)) {
            return engine.search(target, assignment.startInclusive(), assignment.endExclusive(), cancelSearch);
        }
    }
}
