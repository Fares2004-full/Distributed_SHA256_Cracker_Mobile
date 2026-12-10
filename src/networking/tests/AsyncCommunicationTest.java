package networking.tests;

import networking.TcpClient;
import networking.TcpServer;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * NET-05 acceptance criteria: independent sending/receiving through the shared transport,
 * with no business logic living inside it. The server's SlowTaskListener simulates a
 * long-running dummy task on its own thread; while that task is still sleeping, the
 * client sends a "PING" control message and must get "PING_ACK" back before "TASK_DONE"
 * arrives. That ordering is only possible if the transport's reader/writer threads are
 * not blocked by whatever the application does with a message.
 */
public final class AsyncCommunicationTest {

    private static final long TASK_DELAY_MS = 600;

    public static void run() throws Exception {
        TcpServer server = new TcpServer(0, new SlowTaskListener(TASK_DELAY_MS));
        server.start();
        int port = server.localPort();

        RecordingListener clientListener = new RecordingListener(2); // expects PING_ACK then TASK_DONE
        TcpClient client = new TcpClient("127.0.0.1", port, clientListener);
        client.start();

        client.send("TASK".getBytes(StandardCharsets.UTF_8));
        Thread.sleep(100); // give the server time to start the slow task before the control message
        client.send("PING".getBytes(StandardCharsets.UTF_8));

        boolean gotBoth = clientListener.awaitAll(3000);
        List<String> order = clientListener.received();

        TestRunner.assertTrue("async: both replies arrived", gotBoth && order.size() == 2);
        TestRunner.assertTrue("async: control message (PING_ACK) answered before the slow TASK_DONE",
                !order.isEmpty() && order.get(0).equals("PING_ACK"));

        client.stop();
        server.stop();
    }
}
