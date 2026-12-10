package worker.task;

import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import worker.lifecycle.WorkerApplication;

public class WorkerTaskProcessor<T, R> {

    private final TaskEngine<T, R> engine;
    private final TaskTransport<T, R> transport;
    private final BooleanSupplier readyCheck;

    public WorkerTaskProcessor(
            TaskEngine<T, R> engine,
            TaskTransport<T, R> transport
    ) {
        this(engine, transport, () -> true);
    }

    public WorkerTaskProcessor(
            TaskEngine<T, R> engine,
            TaskTransport<T, R> transport,
            WorkerApplication application
    ) {
        this(
                engine,
                transport,
                Objects.requireNonNull(application, "Worker application cannot be null")::isRunning
        );
    }

    public WorkerTaskProcessor(
            TaskEngine<T, R> engine,
            TaskTransport<T, R> transport,
            BooleanSupplier readyCheck
    ) {
        this.engine = Objects.requireNonNull(engine, "Task engine cannot be null");
        this.transport = Objects.requireNonNull(transport, "Task transport cannot be null");
        this.readyCheck = Objects.requireNonNull(readyCheck, "Ready check cannot be null");
    }

    public TaskProcessingOutcome processNext() {
        if (!readyCheck.getAsBoolean()) {
            throw new IllegalStateException("Worker is not running; cannot process tasks");
        }

        // Step 1: Receive a task
        Optional<T> receivedTask;
        try {
            receivedTask = Objects.requireNonNull(
                    transport.receiveTask(),
                    "Transport must return a non-null Optional"
            );
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new WorkerTaskProcessingException("Interrupted while receiving task", exception);
        } catch (Exception exception) {
            throw new WorkerTaskProcessingException("Failed to receive task", exception);
        }

        if (receivedTask.isEmpty()) {
            return TaskProcessingOutcome.NO_TASK;
        }

        T task = receivedTask.get();

        // Step 2: Execute the task
        R result;
        try {
            result = engine.execute(task);
        } catch (Exception executionError) {
            if (executionError instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }

            // Step 3: Report execution failure
            try {
                transport.reportFailure(task, executionError);
            } catch (Exception reportingError) {
                if (reportingError instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                executionError.addSuppressed(reportingError);
                throw new WorkerTaskProcessingException(
                        "Task execution failed and reporting failed",
                        executionError
                );
            }

            return TaskProcessingOutcome.EXECUTION_FAILED;
        }

        // Step 4: Report successful execution
        try {
            transport.reportSuccess(task, result);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new WorkerTaskProcessingException("Interrupted while reporting success", exception);
        } catch (Exception reportingError) {
            throw new WorkerTaskProcessingException(
                    "Task executed successfully, but reporting failed",
                    reportingError
            );
        }

        return TaskProcessingOutcome.COMPLETED;
    }
}