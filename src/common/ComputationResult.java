package common;

public record ComputationResult(ComputationStatus status, String value) {
    public ComputationResult {
        if (value == null && status == ComputationStatus.FOUND) {
            throw new IllegalArgumentException("Found should have value");
        } else if (value != null && status != ComputationStatus.FOUND) {
            throw new IllegalArgumentException("Only FOUND can have a value");
        } else if (status == null) {
            throw new IllegalArgumentException("Status can't be null");
        }
    }
}
