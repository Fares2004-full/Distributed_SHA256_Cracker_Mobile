package worker.shutdown;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public class CancellationToken {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public boolean isCancelled() {
        return cancelled.get();
    }

    public boolean cancel() {
        if (!cancelled.compareAndSet(false, true)) {
            return false;
        }

        for (Runnable listener : listeners) {
            listener.run();
        }
        listeners.clear();
        return true;
    }

    public void onCancel(Runnable listener) {
        Objects.requireNonNull(listener, "Cancellation listener cannot be null");

        if (cancelled.get()) {
            listener.run();
            return;
        }

        listeners.add(listener);

        // Guard against race condition if cancel() ran concurrently
        if (cancelled.get() && listeners.remove(listener)) {
            listener.run();
        }
    }

    public void throwIfCancelled() throws InterruptedException {
        if (cancelled.get()) {
            throw new InterruptedException("Task execution cancelled");
        }
    }
}