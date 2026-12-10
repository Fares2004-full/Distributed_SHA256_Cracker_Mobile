package networking.tests;

import networking.Connection;
import networking.MessageListener;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Test double for the client side of a test: messages arrive asynchronously on a
 * Connection's own reader thread, so a test has to wait for them rather than read a
 * return value. This listener stores the first payload it sees and counts down a latch,
 * so a test thread can block with awaitMessage() instead of guessing with Thread.sleep().
 */
final class CapturingListener implements MessageListener {

    private final CountDownLatch latch = new CountDownLatch(1);
    private volatile byte[] lastPayload;
    private volatile IOException lastDisconnectCause;
    private volatile boolean disconnected;

    @Override
    public void onMessage(Connection connection, byte[] payload) {
        lastPayload = payload;
        latch.countDown();
    }

    @Override
    public void onDisconnect(Connection connection, IOException cause) {
        disconnected = true;
        lastDisconnectCause = cause;
    }

    byte[] awaitMessage(long timeoutMs) throws InterruptedException {
        latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        return lastPayload;
    }

    boolean isDisconnected() {
        return disconnected;
    }

    IOException disconnectCause() {
        return lastDisconnectCause;
    }
}
