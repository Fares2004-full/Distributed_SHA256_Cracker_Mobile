package networking.tests;

import networking.TcpClient;
import networking.TcpServer;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * NET-06 acceptance criteria: disconnections are observable (not silently swallowed) and
 * resources are released afterwards, no leaked sockets or threads keeping a port busy.
 */
public final class ConnectionLifecycleTest {

    public static void run() throws Exception {
        serverDetectsAbruptClientClose();
        clientDetectsServerShutdown();
        stoppedServerReleasesItsPort();
    }

    /** A client that just vanishes (closes its socket) must surface as a disconnect, not a hang. */
    private static void serverDetectsAbruptClientClose() throws Exception {
        DisconnectCapturingListener serverListener = new DisconnectCapturingListener();
        TcpServer server = new TcpServer(0, serverListener);
        server.start();

        Socket rawClient = new Socket("127.0.0.1", server.localPort());
        rawClient.close(); // no goodbye message, just gone -- simulates a crash

        TestRunner.assertTrue("lifecycle: server notices an abruptly closed client",
                serverListener.awaitDisconnect(2000));

        server.stop();
    }

    /** When the server goes away, a connected client must find out, not block forever. */
    private static void clientDetectsServerShutdown() throws Exception {
        TcpServer server = new TcpServer(0, new EchoListener());
        server.start();
        int port = server.localPort();

        DisconnectCapturingListener clientListener = new DisconnectCapturingListener();
        TcpClient client = new TcpClient("127.0.0.1", port, clientListener);
        client.start();

        server.stop(); // closes every accepted connection from the server side

        TestRunner.assertTrue("lifecycle: client notices the server shutting down",
                clientListener.awaitDisconnect(2000));

        client.stop();
    }

    /** stop() must give the port back immediately, not leave it lingering. */
    private static void stoppedServerReleasesItsPort() throws Exception {
        TcpServer server = new TcpServer(0, new EchoListener());
        server.start();
        int port = server.localPort();

        server.stop();

        boolean rebound = false;
        for (int attempt = 0; attempt < 10 && !rebound; attempt++) {
            try (ServerSocket probe = new ServerSocket()) {
                probe.setReuseAddress(true);
                probe.bind(new InetSocketAddress(port));
                rebound = true;
            } catch (Exception e) {
                Thread.sleep(20);
            }
        }
        TestRunner.assertTrue("lifecycle: port " + port + " is free shortly after stop()", rebound);
    }
}
