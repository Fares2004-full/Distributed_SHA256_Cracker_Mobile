package worker.shutdown;

import java.util.Optional;

public interface ControlChannel extends AutoCloseable {

    Optional<ControlSignal> receiveSignal() throws Exception;

    @Override
    void close() throws Exception;
}