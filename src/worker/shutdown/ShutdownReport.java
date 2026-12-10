package worker.shutdown;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public record ShutdownReport(
        ControlSignal signal,
        Instant startedAt,
        Instant completedAt,
        Duration elapsed,
        boolean tasksTerminated
) {
    public ShutdownReport {
        Objects.requireNonNull(signal, "Control signal cannot be null");
        Objects.requireNonNull(startedAt, "Started timestamp cannot be null");
        Objects.requireNonNull(completedAt, "Completed timestamp cannot be null");
        Objects.requireNonNull(elapsed, "Elapsed duration cannot be null");
    }
}