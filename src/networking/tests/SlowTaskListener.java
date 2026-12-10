package networking.tests;

import networking.Connection;
import networking.MessageListener;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Stands in for a slow Coordinator/Worker task. On "TASK" it spawns a separate thread
 * that sleeps (simulating real work) before replying -- it does NOT block inside
 * onMessage(), because onMessage() runs on the Connection's reader thread and blocking
 * there would stop that connection from reading anything else. Any other payload is
 * treated as a control message and gets an immediate "<payload>_ACK" reply, proving the
 * reader thread was free to keep receiving while the task thread was busy.
 */
final class SlowTaskListener implements MessageListener {

    private final long taskDelayMs;

    SlowTaskListener(long taskDelayMs) {
        this.taskDelayMs = taskDelayMs;
    }

    @Override
    public void onMessage(Connection connection, byte[] payload) {
        String text = new String(payload, StandardCharsets.UTF_8);
        if (text.equals("TASK")) {
            Thread taskThread = new Thread(() -> {
                try {
                    Thread.sleep(taskDelayMs);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                connection.send("TASK_DONE".getBytes(StandardCharsets.UTF_8));
            }, "dummy-slow-task");
            taskThread.setDaemon(true);
            taskThread.start();
        } else {
            connection.send((text + "_ACK").getBytes(StandardCharsets.UTF_8));
        }
    }

    @Override
    public void onDisconnect(Connection connection, IOException cause) {
        // not needed for this test double
    }
}
