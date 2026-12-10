package worker.registration;

public class WorkerRegistrationException extends RuntimeException {

    public WorkerRegistrationException(String message, Throwable cause) {
        super(message, cause);
    }

    public WorkerRegistrationException(String message) {
        super(message);
    }
}