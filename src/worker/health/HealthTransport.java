package worker.health;

public interface HealthTransport {
    void sendHealth(WorkerHealthReport report) throws Exception;
}