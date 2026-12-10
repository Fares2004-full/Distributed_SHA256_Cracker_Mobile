package com.cracker.engine;

import java.util.Arrays;
import java.util.HexFormat;

public final class HashUtils {

    private static final HexFormat HEX = HexFormat.of();
    public static final int SHA256_BYTES = 32;
    public static final int SHA256_HEX_LENGTH = 64;
 
    public static byte[] hexToBytes(String hex) {
        if (hex == null) {
            throw new IllegalArgumentException("hex must not be null");    
        }

        String normalized = hex.trim();
        if (!isValidHexSha256(normalized)) {
            throw new IllegalArgumentException("invalid SHA-256 hex input");
        }
        return HEX.parseHex(normalized);
    }

    public static String bytesToHex(byte[] bytes) {
        if (bytes == null || bytes.length != SHA256_BYTES) {
            throw new IllegalArgumentException(
                "Invalid SHA-256 byte array: expected " + SHA256_BYTES + " bytes."
            );
        }
        return HEX.formatHex(bytes);
    }

    public static boolean matches(byte[] computedHash, byte[] targetHash) { 
        if (computedHash == null || targetHash == null || computedHash.length != SHA256_BYTES || targetHash.length != SHA256_BYTES) {
            throw new IllegalArgumentException(
                "Invalid SHA-256 byte array: expected " + SHA256_BYTES + " bytes."
            );
        }
        return Arrays.equals(computedHash, targetHash);
    }
  
    public static boolean isValidHexSha256(String hex) {
        return hex != null && hex.matches("^[0-9a-fA-F]{64}$");
    } 
    
}