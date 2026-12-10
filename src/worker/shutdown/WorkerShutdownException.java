package worker.shutdown;

public class WorkerShutdownException extends RuntimeException {

    public WorkerShutdownException(String message, Throwable cause) {
        super(message, cause);
    }
}