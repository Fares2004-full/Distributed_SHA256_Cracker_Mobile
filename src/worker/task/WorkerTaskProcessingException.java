package worker.task;

public class WorkerTaskProcessingException extends RuntimeException {

    public WorkerTaskProcessingException(String message, Throwable cause) {
        super(message, cause);
    }
}