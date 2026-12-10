package worker.health;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import worker.lifecycle.WorkerApplication;
import worker.lifecycle.WorkerComponent;
import worker.lifecycle.WorkerState;
import worker.registration.WorkerRegistration;

public class WorkerHealthReporter implements WorkerComponent {

    private final HealthTransport transport;
    private final Supplier<WorkerState> stateSupplier;
    private final BooleanSupplier registrationSupplier;
    private final Duration interval;
    private final Clock clock;
    private final HealthScheduler scheduler;
    private final boolean ownsScheduler;
    private final Consumer<Exception> errorHandler;

    private volatile boolean running = false;
    private volatile boolean stopped = false;
    private HealthScheduler.Handle scheduledHandle;

    public WorkerHealthReporter(
            HealthTransport transport,
            WorkerApplication application,
            WorkerRegistration registration,
            Duration interval
    ) {
        this(
                transport,
                Objects.requireNonNull(application, "Worker application cannot be null")::getState,
                Objects.requireNonNull(registration, "Worker registration cannot be null")::isRegistered,
                interval,
                Clock.systemUTC(),
                HealthScheduler.defaultScheduler(),
                true,
                error -> {}
        );
    }

    public WorkerHealthReporter(
            HealthTransport transport,
            WorkerApplication application,
            WorkerRegistration registration,
            Duration interval,
            Clock clock,
            HealthScheduler scheduler
    ) {
        this(
                transport,
                Objects.requireNonNull(application, "Worker application cannot be null")::getState,
                Objects.requireNonNull(registration, "Worker registration cannot be null")::isRegistered,
                interval,
                clock,
                scheduler,
                false,
                error -> {}
        );
    }

    public WorkerHealthReporter(
            HealthTransport transport,
            Supplier<WorkerState> stateSupplier,
            BooleanSupplier registrationSupplier,
            Duration interval,
            Clock clock,
            HealthScheduler scheduler,
            Consumer<Exception> errorHandler
    ) {
        this(
                transport,
                stateSupplier,
                registrationSupplier,
                interval,
                clock,
                scheduler,
                false,
                errorHandler
        );
    }

    private WorkerHealthReporter(
            HealthTransport transport,
            Supplier<WorkerState> stateSupplier,
            BooleanSupplier registrationSupplier,
            Duration interval,
            Clock clock,
            HealthScheduler scheduler,
            boolean ownsScheduler,
            Consumer<Exception> errorHandler
    ) {
        this.transport = Objects.requireNonNull(transport, "Health transport cannot be null");
        this.stateSupplier = Objects.requireNonNull(stateSupplier, "State supplier cannot be null");
        this.registrationSupplier = Objects.requireNonNull(
                registrationSupplier,
                "Registration supplier cannot be null"
        );
        this.interval = validateInterval(interval);
        this.clock = Objects.requireNonNull(clock, "Clock cannot be null");
        this.scheduler = Objects.requireNonNull(scheduler, "Health scheduler cannot be null");
        this.ownsScheduler = ownsScheduler;
        this.errorHandler = Objects.requireNonNull(errorHandler, "Error handler cannot be null");
    }

    @Override
    public synchronized void start() {
        if (stopped) {
            throw new IllegalStateException("Health reporter cannot restart after shutdown");
        }

        if (running) {
            throw new IllegalStateException("Health reporter is already running");
        }

        running = true;
        scheduledHandle = scheduler.scheduleAtFixedRate(this::runPeriodicTick, interval);
    }

    @Override
    public synchronized void stop() {
        if (stopped) {
            return;
        }

        running = false;
        stopped = true;

        if (scheduledHandle != null) {
            scheduledHandle.cancel();
            scheduledHandle = null;
        }

        if (ownsScheduler) {
            scheduler.shutdown();
        }
    }

    public void shutdown() {
        stop();
    }

    public boolean isRunning() {
        return running;
    }

    public void reportOnce() {
        WorkerState currentState = Objects.requireNonNull(
                stateSupplier.get(),
                "Worker state cannot be null"
        );
        boolean isRegistered = registrationSupplier.getAsBoolean();
        Instant now = Instant.now(clock);

        WorkerHealthReport report = new WorkerHealthReport(currentState, isRegistered, now);

        try {
            transport.sendHealth(report);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new WorkerHealthReportingException("Interrupted while sending health report", exception);
        } catch (Exception exception) {
            throw new WorkerHealthReportingException("Failed to send health report", exception);
        }
    }

    private void runPeriodicTick() {
        if (!running || !registrationSupplier.getAsBoolean()) {
            return;
        }

        try {
            reportOnce();
        } catch (WorkerHealthReportingException exception) {
            errorHandler.accept(exception);
        }
    }

    private static Duration validateInterval(Duration interval) {
        Objects.requireNonNull(interval, "Health reporting interval cannot be null");
        if (interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("Health reporting interval must be positive");
        }
        return interval;
    }
}