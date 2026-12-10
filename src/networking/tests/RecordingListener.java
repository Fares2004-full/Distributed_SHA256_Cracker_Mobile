package networking.tests;

import networking.Connection;
import networking.MessageListener;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Records every payload (as a String) in the order the reader thread delivered it. */
final class RecordingListener implements MessageListener {

    private final List<String> received = new CopyOnWriteArrayList<>();
    private final CountDownLatch latch;

    RecordingListener(int expectedMessageCount) {
        this.latch = new CountDownLatch(expectedMessageCount);
    }

    @Override
    public void onMessage(Connection connection, byte[] payload) {
        received.add(new String(payload, StandardCharsets.UTF_8));
        latch.countDown();
    }

    @Override
    public void onDisconnect(Connection connection, IOException cause) {
        // not needed for this test double
    }

    boolean awaitAll(long timeoutMs) throws InterruptedException {
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS);
    }

    List<String> received() {
        return received;
    }
}
