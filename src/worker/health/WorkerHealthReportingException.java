package worker.health;

public class WorkerHealthReportingException extends RuntimeException {

    public WorkerHealthReportingException(String message, Throwable cause) {
        super(message, cause);
    }
}