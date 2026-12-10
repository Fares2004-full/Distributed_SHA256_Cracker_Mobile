package networking;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;


public final class TcpServer implements NetworkComponent {

    private final int port;
    private final InetAddress bindAddress;
    private final MessageListener listener;
    private final List<Connection> connections = new CopyOnWriteArrayList<>();

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;


    public TcpServer(int port, MessageListener listener) {
        this(port, null, listener);
    }

    public TcpServer(int port, InetAddress bindAddress, MessageListener listener) {
        this.port = port;
        this.bindAddress = bindAddress;
        this.listener = listener;
    }


    @Override
    public synchronized void start() throws IOException {
        if (running) {
            return;
        }
        ServerSocket socket = new ServerSocket();
        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(bindAddress, port));
        } catch (IOException | RuntimeException failure) {
            try {
                socket.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
        serverSocket = socket;
        running = true;
        acceptThread = new Thread(this::acceptLoop, "tcp-server-accept-" + serverSocket.getLocalPort());
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                Connection connection = new Connection(clientSocket, listener);
                connections.add(connection);
                connection.start();
            } catch (IOException e) {
      
                if (running) {
                    System.err.println("TcpServer accept error: " + e.getMessage());
                }
            }
        }
    }


    @Override
    public synchronized void stop() throws IOException {
        if (!running) {
            return;
        }
        running = false;
        try {
            serverSocket.close();
        } finally {
            for (Connection connection : connections) {
                connection.stop();
            }
            connections.clear();
        }
    }

    public int localPort() {
        return serverSocket.getLocalPort();
    }

    /** A live snapshot of currently connected clients. */
    public List<Connection> connections() {
        return List.copyOf(connections);
    }
}
