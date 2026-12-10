package com.cracker.engine;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class SequentialCracker {

    private final KeyspaceCodec codec;

    public SequentialCracker(KeyspaceCodec codec) {
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
    }

   
    public SearchResult search(String targetHex) {
        return search(HashUtils.hexToBytes(targetHex), 0L, codec.getKeyspaceSize());
    }

   
    public SearchResult search(String targetHex, long startInclusive, long endExclusive) {
        return search(HashUtils.hexToBytes(targetHex), startInclusive, endExclusive);
    }


    public SearchResult search(byte[] targetHash, long startInclusive, long endExclusive) {
        Objects.requireNonNull(targetHash, "targetHash must not be null");
        
        if (targetHash.length != HashUtils.SHA256_BYTES) {
            throw new IllegalArgumentException(
                "targetHash must be " + HashUtils.SHA256_BYTES + " bytes, got " + targetHash.length
            );
        }
 
        if (startInclusive < 0 || endExclusive < startInclusive || endExclusive > codec.getKeyspaceSize()) {
            throw new IllegalArgumentException(
                "Invalid range [" + startInclusive + ", " + endExclusive + ") for keyspace size " + codec.getKeyspaceSize()
            );
        }

        Sha256Hasher hasher = new Sha256Hasher();
        int[] digits = new int[codec.getPasswordLength()];
        byte[] candidateBuffer = new byte[codec.getPasswordLength()];
        long hashesComputed = 0L;

        long startTime = System.nanoTime();
        codec.initState(startInclusive, digits, candidateBuffer);

        for (long idx = startInclusive; idx < endExclusive; idx++) {
            hashesComputed++;

            if (hasher.hashAndMatch(candidateBuffer, targetHash)) {
                long totalTime = System.nanoTime() - startTime;
                String match = new String(candidateBuffer, StandardCharsets.US_ASCII);
                return SearchResult.found(match, idx, hashesComputed, totalTime);
            }

            if (idx + 1 < endExclusive) {
                codec.increment(digits, candidateBuffer);
            }
        }
        

        long totalTime = System.nanoTime() - startTime;
        return SearchResult.notFound(hashesComputed, totalTime);
    }
}