package networking;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketAddress;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;


public final class Connection implements NetworkComponent {

    private final Socket socket;
    private final InputStream input;
    private final OutputStream output;
    private final MessageListener listener;
    private final BlockingQueue<byte[]> sendQueue = new LinkedBlockingQueue<>();

    private volatile boolean running;
    private Thread readerThread;
    private Thread writerThread;

    public Connection(Socket socket, MessageListener listener) throws IOException {
        this.socket = socket;
        this.listener = listener;
        this.input = new BufferedInputStream(socket.getInputStream());
        this.output = new BufferedOutputStream(socket.getOutputStream());
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        String tag = String.valueOf(remoteAddress());
        readerThread = new Thread(this::readLoop, "conn-reader-" + tag);
        writerThread = new Thread(this::writeLoop, "conn-writer-" + tag);
        readerThread.setDaemon(true);
        writerThread.setDaemon(true);
        readerThread.start();
        writerThread.start();
    }

    public void send(byte[] payload) {
        if (!running) {
            throw new IllegalStateException("Connection is closed, cannot send");
        }
        sendQueue.offer(payload);
    }

    private void readLoop() {
        try {
            while (running) {
                byte[] payload = FrameCodec.readFrame(input);
                listener.onMessage(this, payload);
            }
        } catch (EOFException eof) {
            notifyDisconnect(null);
        } catch (IOException e) {
            notifyDisconnect(e);
        } finally {
            close();
        }
    }

    private void writeLoop() {
        try {
            while (running) {
                byte[] payload = sendQueue.poll(200, TimeUnit.MILLISECONDS);
                if (payload != null) {
                    FrameCodec.writeFrame(output, payload);
                }
            }
        } catch (IOException e) {
            notifyDisconnect(e);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            close();
        }
    }

    private void notifyDisconnect(IOException cause) {
        if (running) {
            listener.onDisconnect(this, cause);
        }
    }

    @Override
    public void stop() {
        close();
    }

    private synchronized void close() {
        if (!running) {
            return;
        }
        running = false;
        try {
            socket.close();
        } catch (IOException ignored) {
            // socket is going away either way
        }
        if (readerThread != null && Thread.currentThread() != readerThread) {
            readerThread.interrupt();
        }
        if (writerThread != null && Thread.currentThread() != writerThread) {
            writerThread.interrupt();
        }
    }

    public boolean isOpen() {
        return running && !socket.isClosed();
    }

    public SocketAddress remoteAddress() {
        return socket.getRemoteSocketAddress();
    }
}
