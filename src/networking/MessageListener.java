package networking;

import java.io.IOException;


public interface MessageListener {

    void onMessage(Connection connection, byte[] payload);

    void onDisconnect(Connection connection, IOException cause);
}
