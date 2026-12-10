package com.cracker.engine;

public record SearchResult(
        boolean found,
        boolean cancelled,
        String password,
        long foundIndex,
        long hashesComputed,
        long elapsedNanos
) {
    public static SearchResult found(String password, long foundIndex, long hashesComputed, long elapsedNanos) {
        return new SearchResult(true, false, password, foundIndex, hashesComputed, elapsedNanos);
    }

    public static SearchResult notFound(long hashesComputed, long elapsedNanos) {
        return new SearchResult(false, false, null, -1L, hashesComputed, elapsedNanos);
    }

    public static SearchResult cancelled(long hashesComputed, long elapsedNanos) {
        return new SearchResult(false, true, null, -1L, hashesComputed, elapsedNanos);
    }

    public double elapsedSeconds() {
        return elapsedNanos / 1_000_000_000.0;
    }

    public double hashesPerSecond() {
        if (elapsedNanos <= 0) {
            return 0.0;
        }
        return hashesComputed / elapsedSeconds();
    }
} 

