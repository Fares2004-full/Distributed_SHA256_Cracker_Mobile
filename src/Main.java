import common.Assignment;
import common.AssignmentResult;
import coordinator.CoordinatorListener;
import networking.TcpServer;

import java.net.InetAddress;
import java.util.List;

public class Main {
    private static final String LOCALHOST = "127.0.0.1";
    private static final int TIMEOUT_MILLIS = 5_000;

    public static void main(String[] args) throws Exception {
        CoordinatorMain.printResult(runAssignment(CoordinatorMain.demoAssignments(1).get(0)));
    }

    static AssignmentResult runAssignment(Assignment assignment) throws Exception {
        CoordinatorListener coordinator = new CoordinatorListener(List.of(assignment));
        TcpServer server = new TcpServer(0, InetAddress.getByName(LOCALHOST), coordinator);
        server.start();
        try {
            WorkerMain.runAssignment(LOCALHOST, server.localPort());
            return coordinator.awaitResults(TIMEOUT_MILLIS).get(0);
        } finally {
            coordinator.close();
            server.stop();
        }
    }
}
