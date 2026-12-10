package worker.task;

import java.util.Optional;

public interface TaskTransport<T, R> {

    Optional<T> receiveTask() throws Exception;

    void reportSuccess(T task, R result) throws Exception;

    void reportFailure(T task, Exception error) throws Exception;
}