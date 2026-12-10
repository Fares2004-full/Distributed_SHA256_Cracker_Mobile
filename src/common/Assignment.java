package common;

public record Assignment(long attemptId, long startInclusive, long endExclusive,
                         String targetHash, String alphabet, int length) {
    public Assignment {
        if (attemptId <= 0) {
            throw new IllegalArgumentException("Assignment attempt ID must be positive");
        }
        if (startInclusive < 0 || endExclusive <= startInclusive) {
            throw new IllegalArgumentException("Assignment requires a nonempty range with a nonnegative start");
        }
        if (alphabet == null || alphabet.isEmpty() || length <= 0) {
            throw new IllegalArgumentException("Assignment requires an alphabet and a positive candidate length");
        }
    }
}
