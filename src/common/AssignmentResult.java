package common;

public record AssignmentResult(long chunkId, long attemptId, ComputationStatus status,
                               long hashesComputed, long elapsedNanos, long matchIndex, String match) {
    public AssignmentResult(long chunkId, long attemptId, ComputationStatus status,
                            long hashesComputed, long elapsedNanos) {
        this(chunkId, attemptId, status, hashesComputed, elapsedNanos, -1, null);
    }

    public AssignmentResult {
        if (chunkId < 0 || attemptId <= 0 || status == null || hashesComputed < 0 || elapsedNanos < 0) {
            throw new IllegalArgumentException("Invalid assignment result");
        }
        if (status == ComputationStatus.FOUND) {
            if (matchIndex < chunkId || match == null || match.isEmpty()) {
                throw new IllegalArgumentException("FOUND requires a match and its index");
            }
        } else if (matchIndex != -1 || match != null) {
            throw new IllegalArgumentException("Unexpected match details for " + status);
        }
    }
}
