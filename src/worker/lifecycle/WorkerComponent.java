package worker.lifecycle;

public interface WorkerComponent {

//    WorkerComponent NO_OP = new WorkerComponent() {
//        @Override
//        public void start() {
//            // No-op
//        }
//
//        @Override
//        public void stop() {
//            // No-op
//        }
//    };

    void start() throws Exception;

    void stop() throws Exception;
}