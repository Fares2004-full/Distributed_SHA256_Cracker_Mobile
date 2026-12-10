package com.cracker.engine;

import java.security.DigestException;
import java.security.MessageDigest;
import java.util.Arrays;


public final class Sha256Hasher {

    private final MessageDigest digest;
    private final byte[] hashBuffer;

    public Sha256Hasher() {
        try {
            this.digest = MessageDigest.getInstance("SHA-256");
            this.hashBuffer = new byte[HashUtils.SHA256_BYTES];
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

  
    public boolean hashAndMatch(byte[] candidateBytes, byte[] targetHash) {
        try {
            digest.update(candidateBytes);
            // Writes directly into hashBuffer and automatically resets the digest
            digest.digest(hashBuffer, 0, HashUtils.SHA256_BYTES);
            return Arrays.equals(hashBuffer, targetHash);
        } catch (DigestException e) {
            throw new IllegalStateException("Failed to compute SHA-256 digest", e);
        }
    }

    public String hash(byte[] input) {
        byte[] out = digest.digest(input);
        return HashUtils.bytesToHex(out);
    }
}