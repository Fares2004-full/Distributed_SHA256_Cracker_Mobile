package worker.registration;

import java.util.Objects;
import worker.lifecycle.WorkerComponent;

public class WorkerRegistration implements WorkerComponent {

    private final RegistrationGateway gateway;
    private boolean registered = false;

    public WorkerRegistration(RegistrationGateway gateway) {
        this.gateway = Objects.requireNonNull(
                gateway,
                "Registration gateway cannot be null"
        );
    }

    @Override
    public synchronized void start() {
        register();
    }

    @Override
    public synchronized void stop() {
        registered = false;
    }

    public synchronized void register() {
        if (registered) {
            return;
        }

        try {
            RegistrationResult result = Objects.requireNonNull(
                    gateway.register(),
                    "Registration result cannot be null"
            );

            if (!result.accepted()) {
                String reason = (result.reason() == null || result.reason().isBlank())
                        ? "No reason provided"
                        : result.reason();
                throw new WorkerRegistrationException(
                        "Coordinator rejected worker registration: " + reason
                );
            }

            registered = true;

        } catch (WorkerRegistrationException exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new WorkerRegistrationException("Worker registration interrupted", exception);
        } catch (Exception exception) {
            throw new WorkerRegistrationException("Worker registration failed", exception);
        }
    }

    public synchronized boolean isRegistered() {
        return registered;
    }
}