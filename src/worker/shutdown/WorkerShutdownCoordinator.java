package worker.shutdown;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import worker.health.WorkerHealthReporter;
import worker.lifecycle.WorkerApplication;
import worker.task.TaskProcessingOutcome;
import worker.task.WorkerTaskProcessor;

public class WorkerShutdownCoordinator {

    private final WorkerApplication application;
    private final WorkerTaskProcessor<?, ?> taskProcessor;
    private final WorkerHealthReporter healthReporter;
    private final ControlChannel controlChannel;
    private final List<AutoCloseable> managedResources;
    private final Duration shutdownTimeout;
    private final Clock clock;
    private final Consumer<Exception> errorHandler;

    private final CancellationToken cancellationToken = new CancellationToken();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean shutdownInitiated = new AtomicBoolean(false);
    private final CompletableFuture<ShutdownReport> shutdownFuture = new CompletableFuture<>();

    private ExecutorService taskExecutor;
    private ExecutorService controlExecutor;
    private volatile Future<?> taskLoopFuture;

    public WorkerShutdownCoordinator(
            WorkerApplication application,
            WorkerTaskProcessor<?, ?> taskProcessor,
            WorkerHealthReporter healthReporter,
            ControlChannel controlChannel,
            Duration shutdownTimeout
    ) {
        this(
                application,
                taskProcessor,
                healthReporter,
                controlChannel,
                List.of(),
                shutdownTimeout,
                Clock.systemUTC(),
                error -> {}
        );
    }

    public WorkerShutdownCoordinator(
            WorkerApplication application,
            WorkerTaskProcessor<?, ?> taskProcessor,
            WorkerHealthReporter healthReporter,
            ControlChannel controlChannel,
            List<AutoCloseable> managedResources,
            Duration shutdownTimeout,
            Clock clock,
            Consumer<Exception> errorHandler
    ) {
        this.application = Objects.requireNonNull(application, "Worker application cannot be null");
        this.taskProcessor = Objects.requireNonNull(taskProcessor, "Task processor cannot be null");
        this.healthReporter = Objects.requireNonNull(healthReporter, "Health reporter cannot be null");
        this.controlChannel = Objects.requireNonNull(controlChannel, "Control channel cannot be null");
        this.managedResources = new ArrayList<>(
                Objects.requireNonNull(managedResources, "Managed resources cannot be null")
        );
        this.shutdownTimeout = validateTimeout(shutdownTimeout);
        this.clock = Objects.requireNonNull(clock, "Clock cannot be null");
        this.errorHandler = Objects.requireNonNull(errorHandler, "Error handler cannot be null");
    }

    public synchronized void start() {
        if (shutdownInitiated.get()) {
            throw new IllegalStateException("Shutdown coordinator cannot start after shutdown");
        }

        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("Shutdown coordinator is already started");
        }

        taskExecutor = Executors.newSingleThreadExecutor(runnable ->
                new Thread(runnable, "worker-task-runner")
        );
        controlExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "worker-control-listener");
            thread.setDaemon(true);
            return thread;
        });

        taskLoopFuture = taskExecutor.submit(this::runTaskLoop);
        controlExecutor.submit(this::listenForControlSignals);
    }

    public ShutdownReport shutdown() {
        return handleSignal(ControlSignal.SHUTDOWN);
    }

    public ShutdownReport handleSignal(ControlSignal signal) {
        Objects.requireNonNull(signal, "Control signal cannot be null");

        if (!shutdownInitiated.compareAndSet(false, true)) {
            return shutdownFuture.join();
        }

        Instant startedAt = Instant.now(clock);
        WorkerShutdownException cleanupError = null;

        // 1. Signal cooperative cancellation immediately
        cancellationToken.cancel();

        // 2. Interrupt running task and wait for task thread to terminate
        boolean tasksTerminated = true;
        Future<?> activeTask = taskLoopFuture;
        if (activeTask != null) {
            activeTask.cancel(true);
        }

        ExecutorService currentTaskExecutor = taskExecutor;
        if (currentTaskExecutor != null) {
            currentTaskExecutor.shutdownNow();
            try {
                tasksTerminated = currentTaskExecutor.awaitTermination(
                        shutdownTimeout.toNanos(),
                        TimeUnit.NANOSECONDS
                );
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                tasksTerminated = false;
                cleanupError = recordError(cleanupError, "Interrupted while waiting for tasks to stop", exception);
            }
        }

        // 3. Stop periodic health reporting (#23)
        try {
            healthReporter.stop();
        } catch (Exception exception) {
            cleanupError = recordError(cleanupError, "Failed to stop health reporter", exception);
        }

        // 4. Shut down worker lifecycle components in reverse order (#20)
        try {
            application.shutdown();
        } catch (Exception exception) {
            cleanupError = recordError(cleanupError, "Failed to shut down worker application", exception);
        }

        // 5. Close control channel and any extra managed resources (connections, streams, etc.)
        cleanupError = closeResource(controlChannel, cleanupError);
        for (int i = managedResources.size() - 1; i >= 0; i--) {
            cleanupError = closeResource(managedResources.get(i), cleanupError);
        }

        // 6. Stop the control listener executor last
        ExecutorService currentControlExecutor = controlExecutor;
        if (currentControlExecutor != null) {
            currentControlExecutor.shutdownNow();
        }

        Instant completedAt = Instant.now(clock);
        Duration elapsed = Duration.between(startedAt, completedAt);
        ShutdownReport report = new ShutdownReport(
                signal,
                startedAt,
                completedAt,
                elapsed,
                tasksTerminated
        );

        shutdownFuture.complete(report);

        if (cleanupError != null) {
            throw cleanupError;
        }

        return report;
    }

    public CancellationToken getCancellationToken() {
        return cancellationToken;
    }

    public boolean isShutdown() {
        return shutdownInitiated.get();
    }

    public Optional<ShutdownReport> getShutdownReport() {
        return shutdownFuture.isDone() ? Optional.of(shutdownFuture.join()) : Optional.empty();
    }

    private void runTaskLoop() {
        while (!cancellationToken.isCancelled()
                && !Thread.currentThread().isInterrupted()
                && application.isRunning()) {
            try {
                TaskProcessingOutcome outcome = taskProcessor.processNext();
                if (outcome == TaskProcessingOutcome.NO_TASK) {
                    break;
                }
            } catch (Exception exception) {
                if (cancellationToken.isCancelled() || Thread.currentThread().isInterrupted()) {
                    break;
                }
                errorHandler.accept(exception);
                break;
            }
        }
    }

    private void listenForControlSignals() {
        while (!cancellationToken.isCancelled() && !Thread.currentThread().isInterrupted()) {
            try {
                Optional<ControlSignal> signal = Objects.requireNonNull(
                        controlChannel.receiveSignal(),
                        "Control channel must return a non-null Optional"
                );

                if (signal.isPresent()) {
                    handleSignal(signal.get());
                    return;
                }

                // Channel closed cleanly without an explicit signal
                handleSignal(ControlSignal.SHUTDOWN);
                return;

            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception exception) {
                if (!cancellationToken.isCancelled()) {
                    errorHandler.accept(exception);
                    handleSignal(ControlSignal.SHUTDOWN);
                }
                return;
            }
        }
    }

    private WorkerShutdownException closeResource(
            AutoCloseable resource,
            WorkerShutdownException currentError
    ) {
        if (resource == null) {
            return currentError;
        }

        try {
            resource.close();
            return currentError;
        } catch (Exception exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return recordError(currentError, "Failed to close worker resource", exception);
        }
    }

    private static WorkerShutdownException recordError(
            WorkerShutdownException currentError,
            String message,
            Exception cause
    ) {
        if (currentError == null) {
            return new WorkerShutdownException(message, cause);
        }
        currentError.addSuppressed(cause);
        return currentError;
    }

    private static Duration validateTimeout(Duration timeout) {
        Objects.requireNonNull(timeout, "Shutdown timeout cannot be null");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("Shutdown timeout must be positive");
        }
        return timeout;
    }
}