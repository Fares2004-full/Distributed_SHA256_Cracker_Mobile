package networking.tests;

import networking.TcpClient;
import networking.TcpServer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * NET-04 acceptance criteria: several clients talk to the same server at once, and none
 * of them sees another client's message. Each accepted socket gets its own Connection
 * with its own queue and threads (see TcpServer.acceptLoop), so there is no shared
 * mutable state between clients to leak across -- this test is what proves that claim.
 */
public final class MultipleClientsTest {

    private static final int CLIENT_COUNT = 5;

    public static void run() throws Exception {
        TcpServer server = new TcpServer(0, new EchoListener());
        server.start();
        int port = server.localPort();

        List<TcpClient> clients = new ArrayList<>();
        List<CapturingListener> listeners = new ArrayList<>();

        for (int i = 0; i < CLIENT_COUNT; i++) {
            CapturingListener listener = new CapturingListener();
            TcpClient client = new TcpClient("127.0.0.1", port, listener);
            client.start();
            clients.add(client);
            listeners.add(listener);
        }

        for (int i = 0; i < CLIENT_COUNT; i++) {
            clients.get(i).send(("client-" + i).getBytes(StandardCharsets.UTF_8));
        }

        boolean allCorrect = true;
        for (int i = 0; i < CLIENT_COUNT; i++) {
            byte[] received = listeners.get(i).awaitMessage(2000);
            String expected = "client-" + i;
            String actual = received == null ? null : new String(received, StandardCharsets.UTF_8);
            if (!expected.equals(actual)) {
                allCorrect = false;
            }
        }
        TestRunner.assertTrue(CLIENT_COUNT + " concurrent clients each get only their own echo back",
                allCorrect);

        TestRunner.assertTrue("server sees exactly " + CLIENT_COUNT + " independent connections",
                server.connections().size() == CLIENT_COUNT);

        for (TcpClient client : clients) {
            client.stop();
        }
        server.stop();
    }
}
