package worker.lifecycle;

import java.util.Objects;

public record WorkerDependencies(
        WorkerComponent engine,
        WorkerComponent transport,
        WorkerComponent registration
) {
    public WorkerDependencies {
        Objects.requireNonNull(engine, "Engine cannot be null");
        Objects.requireNonNull(transport, "Transport cannot be null");
        Objects.requireNonNull(registration, "Registration cannot be null");
    }

//    public WorkerDependencies(WorkerComponent engine, WorkerComponent transport) {
//        this(engine, transport, WorkerComponent.NO_OP);
//    }
}