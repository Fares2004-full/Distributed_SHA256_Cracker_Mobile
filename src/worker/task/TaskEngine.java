package worker.task;

public interface TaskEngine<T, R> {
    R execute(T task) throws Exception;
}