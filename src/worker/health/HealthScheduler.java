package worker.health;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public interface HealthScheduler {

    Handle scheduleAtFixedRate(Runnable task, Duration interval);

    default void shutdown() {
        // Optional cleanup for schedulers that own background threads
    }

    @FunctionalInterface
    interface Handle {
        void cancel();
    }

    static HealthScheduler defaultScheduler() {
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "worker-health-reporter");
            thread.setDaemon(true);
            return thread;
        });

        return new HealthScheduler() {
            @Override
            public Handle scheduleAtFixedRate(Runnable task, Duration interval) {
                Objects.requireNonNull(task, "Task cannot be null");
                Objects.requireNonNull(interval, "Interval cannot be null");

                long periodNanos = interval.toNanos();
                ScheduledFuture<?> future = executor.scheduleAtFixedRate(
                        task,
                        periodNanos,
                        periodNanos,
                        TimeUnit.NANOSECONDS
                );

                return () -> future.cancel(true);
            }

            @Override
            public void shutdown() {
                executor.shutdownNow();
            }
        };
    }
}