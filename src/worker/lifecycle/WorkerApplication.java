package worker.lifecycle;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class WorkerApplication {

    private final WorkerDependencies dependencies;
    private final List<WorkerComponent> startedComponents = new ArrayList<>();
    private WorkerState state = WorkerState.NEW;

    public WorkerApplication(WorkerDependencies dependencies) {
        this.dependencies = Objects.requireNonNull(
                dependencies,
                "Worker dependencies cannot be null"
        );
    }

    public synchronized void start() {
        if (state != WorkerState.NEW) {
            throw new IllegalStateException("Worker cannot start from state: " + state);
        }

        state = WorkerState.STARTING;

        try {
            // Startup order: engine -> transport -> registration
            startComponent(dependencies.engine());
            startComponent(dependencies.transport());
            startComponent(dependencies.registration());

            state = WorkerState.RUNNING;

        } catch (Exception exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }

            state = WorkerState.FAILED;
            stopStartedComponents(exception);

            throw new WorkerLifecycleException("Failed to start worker application", exception);
        }
    }

    public synchronized void shutdown() {
        // Repeated shutdown is safe (idempotent)
        if (state == WorkerState.TERMINATED
                || state == WorkerState.FAILED
                || state == WorkerState.STOPPING) {
            return;
        }

        if (state == WorkerState.NEW) {
            state = WorkerState.TERMINATED;
            return;
        }

        state = WorkerState.STOPPING;

        try {
            stopStartedComponents(null);
            state = WorkerState.TERMINATED;
        } catch (RuntimeException exception) {
            state = WorkerState.FAILED;
            throw exception;
        }
    }

    public synchronized WorkerState getState() {
        return state;
    }

    public synchronized boolean isRunning() {
        return state == WorkerState.RUNNING;
    }

    private void startComponent(WorkerComponent component) throws Exception {
        component.start();
        startedComponents.add(component);
    }

    // Stop components in reverse startup order
    private void stopStartedComponents(Throwable originalError) {
        RuntimeException cleanupError = null;

        for (int i = startedComponents.size() - 1; i >= 0; i--) {
            WorkerComponent component = startedComponents.get(i);
            try {
                component.stop();
            } catch (Exception exception) {
                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }

                if (originalError != null) {
                    originalError.addSuppressed(exception);
                } else if (cleanupError == null) {
                    cleanupError = new WorkerLifecycleException(
                            "Failed to stop worker components",
                            exception
                    );
                } else {
                    cleanupError.addSuppressed(exception);
                }
            }
        }

        startedComponents.clear();

        if (cleanupError != null) {
            throw cleanupError;
        }
    }
}