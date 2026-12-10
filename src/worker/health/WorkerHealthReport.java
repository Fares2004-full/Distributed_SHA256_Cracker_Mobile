package worker.health;

import java.time.Instant;
import java.util.Objects;
import worker.lifecycle.WorkerState;

public record WorkerHealthReport(
        WorkerState state,
        boolean registered,
        Instant timestamp
) {
    public WorkerHealthReport {
        Objects.requireNonNull(state, "Worker state cannot be null");
        Objects.requireNonNull(timestamp, "Timestamp cannot be null");
    }
}