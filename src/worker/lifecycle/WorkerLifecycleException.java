package worker.lifecycle;

public class WorkerLifecycleException extends RuntimeException {

    public WorkerLifecycleException(String message, Throwable cause) {
        super(message, cause);
    }
}