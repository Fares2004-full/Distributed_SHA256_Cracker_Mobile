package coordinator;

import common.MessageCodec;
import networking.Connection;
import networking.FrameCodec;
import networking.MessageListener;
import networking.TcpServer;
import worker.WorkerConnection;
import worker.registration.WorkerRegistration;

import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

public class RegistrationHandshakeTest {
    private static final String LOCALHOST = "127.0.0.1";
    private static final int TIMEOUT_MILLIS = 2_000;

    public static void main(String[] args) throws Exception {
        checkLiveRegistration();
        checkFailedReply(connection -> connection.send(new byte[]{1, 2}), IllegalArgumentException.class);
        checkFailedReply(Connection::stop, EOFException.class);
        checkFailedReply(connection -> {}, TimeoutException.class);
        System.out.println("Registration, duplicate and invalid requests, disconnect, and timeout checks passed.");
    }

    private static void checkLiveRegistration() throws Exception {
        CoordinatorListener listener = new CoordinatorListener();
        TcpServer server = new TcpServer(0, listener);
        server.start();
        try {
            try (WorkerConnection first = new WorkerConnection(LOCALHOST, server.localPort(), 4, TIMEOUT_MILLIS);
                 WorkerConnection second = new WorkerConnection(LOCALHOST, server.localPort(), 2, TIMEOUT_MILLIS)) {
                WorkerRegistration worker = new WorkerRegistration(first);
                worker.start();
                if (!worker.isRegistered() || !second.register().accepted()
                        || first.workerId() <= 0 || second.workerId() <= 0 || first.workerId() == second.workerId()
                        || listener.registeredWorkerCount() != 2) {
                    throw new AssertionError("Workers should register with distinct positive IDs");
                }
            }

            MessageCodec codec = new MessageCodec();
            try (Socket socket = new Socket(LOCALHOST, server.localPort())) {
                socket.setSoTimeout(TIMEOUT_MILLIS);
                FrameCodec.writeFrame(socket.getOutputStream(), codec.encodeRegistered(1));
                expectPeerClosed(socket);
            }
            try (Socket socket = new Socket(LOCALHOST, server.localPort())) {
                socket.setSoTimeout(TIMEOUT_MILLIS);
                byte[] request = codec.encodeRegister(1);
                FrameCodec.writeFrame(socket.getOutputStream(), request);
                codec.decodeRegistered(FrameCodec.readFrame(socket.getInputStream()));
                FrameCodec.writeFrame(socket.getOutputStream(), request);
                expectPeerClosed(socket);
            }

            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MILLIS);
            while (listener.registeredWorkerCount() > 0 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            if (listener.registeredWorkerCount() != 0) {
                throw new AssertionError("Closed workers should be removed from the registration list");
            }
        } finally {
            server.stop();
        }
    }

    private static void expectPeerClosed(Socket socket) throws IOException {
        if (socket.getInputStream().read() != -1) {
            throw new AssertionError("Expected the coordinator to close the connection");
        }
    }

    private static void checkFailedReply(Consumer<Connection> onRequest, Class<? extends Exception> expectedCause)
            throws Exception {
        TcpServer server = new TcpServer(0, new MessageListener() {
            @Override
            public void onMessage(Connection connection, byte[] payload) {
                onRequest.accept(connection);
            }

            @Override
            public void onDisconnect(Connection connection, IOException cause) {}
        });
        server.start();
        try (WorkerConnection gateway = new WorkerConnection(LOCALHOST, server.localPort(), 1, 500)) {
            try {
                gateway.register();
                throw new AssertionError("Expected failure with " + expectedCause.getSimpleName());
            } catch (IOException failure) {
                if (!expectedCause.isInstance(failure.getCause()) || gateway.workerId() != 0) {
                    throw new AssertionError("Unexpected registration result", failure);
                }
            }
        } finally {
            server.stop();
        }
    }
}
