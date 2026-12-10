package networking.tests;

import networking.FrameCodec;
import networking.TcpServer;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * NET-01 acceptance criteria, exercised directly: a loopback client connects to the
 * server, exchanges a dummy message, and both sides release their resources cleanly.
 * The "client" here is a raw java.net.Socket, not TcpClient -- this proves TcpServer
 * works against any TCP peer, not just our own client implementation.
 */
public final class TcpServerLoopbackTest {

    public static void run() throws Exception {
        TcpServer server = new TcpServer(0, new EchoListener());
        server.start();
        int port = server.localPort();

        try (Socket client = new Socket("127.0.0.1", port)) {
            byte[] sent = "HELLO SERVER".getBytes(StandardCharsets.UTF_8);
            FrameCodec.writeFrame(client.getOutputStream(), sent);
            byte[] received = FrameCodec.readFrame(client.getInputStream());

            TestRunner.assertTrue("loopback: echoed payload matches what was sent",
                    Arrays.equals(sent, received));
        }

        server.stop();

        TestRunner.assertTrue("loopback: port is free again after stop()",
                portIsFree(port));
    }

    /**
     * Even after close() returns, the OS can take a few milliseconds to actually free a
     * port at the kernel level -- SO_REUSEADDR allows reuse during TIME_WAIT, but it does
     * not make the release itself instantaneous. So this polls briefly instead of
     * expecting the port back on the very first attempt, which is the realistic way to
     * check "did this get cleaned up" for any OS resource, not just sockets.
     */
    private static boolean portIsFree(int port) throws InterruptedException {
        for (int attempt = 0; attempt < 10; attempt++) {
            try (ServerSocket probe = new ServerSocket()) {
                probe.setReuseAddress(true);
                probe.bind(new InetSocketAddress(port));
                return true;
            } catch (Exception e) {
                Thread.sleep(20);
            }
        }
        return false;
    }
}
