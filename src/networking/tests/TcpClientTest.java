package networking.tests;

import networking.TcpClient;
import networking.TcpServer;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * NET-02 acceptance criteria: a client connects and exchanges a dummy message with a
 * fake/test server, and a failed connection attempt is handled predictably (an
 * IOException with a clear cause, not a hang or a crash).
 */
public final class TcpClientTest {

    public static void run() throws Exception {
        exchangeWithFakeServer();
        connectionFailureIsPredictable();
    }

    private static void exchangeWithFakeServer() throws Exception {
        TcpServer fakeServer = new TcpServer(0, new EchoListener());
        fakeServer.start();
        int port = fakeServer.localPort();

        CapturingListener clientSideListener = new CapturingListener();
        TcpClient client = new TcpClient("127.0.0.1", port, clientSideListener);
        client.start();

        byte[] sent = "ping from client".getBytes(StandardCharsets.UTF_8);
        client.send(sent);
        byte[] received = clientSideListener.awaitMessage(2000);

        TestRunner.assertTrue("client: connected to fake server", client.isConnected());
        TestRunner.assertTrue("client: received the echoed dummy message",
                received != null && Arrays.equals(sent, received));

        client.stop();
        fakeServer.stop();
    }

    private static void connectionFailureIsPredictable() throws IOException {
        int freePort = findFreePortWithNothingListening();

        TcpClient client = new TcpClient("127.0.0.1", freePort, new CapturingListener(), 1000);
        boolean threw = false;
        try {
            client.start();
        } catch (IOException expected) {
            threw = true;
        }

        TestRunner.assertTrue("client: connecting to a closed port throws IOException, not a hang",
                threw);
        TestRunner.assertTrue("client: isConnected() is false after a failed connect",
                !client.isConnected());
    }

    /** Binds and immediately releases a port, so nothing is listening on it. */
    private static int findFreePortWithNothingListening() throws IOException {
        try (ServerSocket probe = new ServerSocket(0)) {
            return probe.getLocalPort();
        }
    }
}
