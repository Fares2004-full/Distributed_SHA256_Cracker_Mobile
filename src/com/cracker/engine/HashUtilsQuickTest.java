package com.cracker.engine;

import java.nio.charset.StandardCharsets;

public class HashUtilsQuickTest {
    public static void main(String[] args) {
        String targetHex = "ed968e840d10d2d313a870bc131a4e2c311d7ad09bdf32b3418147221f51a6e2";
        byte[] targetBytes = HashUtils.hexToBytes(targetHex);

        Sha256Hasher hasher = new Sha256Hasher();

        byte[] candidate1 = "aaaaa".getBytes(StandardCharsets.US_ASCII);
        byte[] candidate2 = "aaaab".getBytes(StandardCharsets.US_ASCII);

        System.out.println("aaaaa matches? " + hasher.hashAndMatch(candidate1, targetBytes)); // true
        System.out.println("aaaab matches? " + hasher.hashAndMatch(candidate2, targetBytes)); // false
    }
}