package networking.tests;

import networking.Connection;
import networking.MessageListener;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Test double that just waits for onDisconnect() to fire, to verify EOF/close detection. */
final class DisconnectCapturingListener implements MessageListener {

    private final CountDownLatch latch = new CountDownLatch(1);

    @Override
    public void onMessage(Connection connection, byte[] payload) {
        // not needed for lifecycle tests
    }

    @Override
    public void onDisconnect(Connection connection, IOException cause) {
        latch.countDown();
    }

    boolean awaitDisconnect(long timeoutMs) throws InterruptedException {
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS);
    }
}
