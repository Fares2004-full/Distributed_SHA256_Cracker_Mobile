package coordinator;

import com.cracker.engine.HashUtils;
import com.cracker.engine.KeyspaceCodec;
import common.Assignment;

public final class SearchJob {
    private final String targetHash;
    private final String alphabet;
    private final int length;
    private final long chunkSize;
    private final long keyspaceSize;
    private long nextStart;

    public SearchJob(String targetHash, String alphabet, int length, long chunkSize) {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("Chunk size must be positive");
        }
        this.targetHash = HashUtils.bytesToHex(HashUtils.hexToBytes(targetHash));
        this.keyspaceSize = new KeyspaceCodec(alphabet, length).getKeyspaceSize();
        this.alphabet = alphabet;
        this.length = length;
        this.chunkSize = chunkSize;
    }

    boolean hasNextChunk() {
        return nextStart < keyspaceSize;
    }

    Assignment nextChunk(long attemptId) {
        long end = nextStart + Math.min(chunkSize, keyspaceSize - nextStart);
        Assignment assignment = new Assignment(attemptId, nextStart, end, targetHash, alphabet, length);
        nextStart = end;
        return assignment;
    }
}
