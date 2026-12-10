package networking.tests;

import networking.Connection;
import networking.MessageListener;

import java.io.IOException;

/**
 * The "dummy message" test double used across several tests: whatever it receives, it
 * sends straight back on the same Connection. Stands in for Coordinator/Worker logic,
 * which Networking must not depend on (see issue "Out of scope" sections).
 */
final class EchoListener implements MessageListener {

    @Override
    public void onMessage(Connection connection, byte[] payload) {
        connection.send(payload);
    }

    @Override
    public void onDisconnect(Connection connection, IOException cause) {
        // no-op: nothing for a plain echo to clean up
    }
}
