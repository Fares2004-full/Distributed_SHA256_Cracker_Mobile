package com.cracker.engine.BenchMark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import com.cracker.engine.HashUtils;
import com.cracker.engine.KeyspaceCodec;
import com.cracker.engine.ParallelCracker;
import com.cracker.engine.SearchResult;
import com.cracker.engine.SequentialCracker;
import com.cracker.engine.Sha256Hasher;
import common.ProcessorCount;

public final class EngineBenchmark {

    private static final int PASSWORD_LENGTH = 6; // 36^6 = 2,176,782,336
    private static final long WARMUP_HASHES = 20_000_000L;
    private static final long BENCHMARK_HASHES = 100_000_000L;
    private static final int TRIALS = 3;
    private static final Path DEFAULT_CSV_PATH = Path.of("benchmark_results.csv");

    private static final String IMPOSSIBLE_HASH_HEX =
            "0000000000000000000000000000000000000000000000000000000000000000";

    public static void main(String[] args) throws InterruptedException {
        Path csvPath = (args.length > 0) ? Path.of(args[0]) : DEFAULT_CSV_PATH;
        KeyspaceCodec codec = new KeyspaceCodec(PASSWORD_LENGTH);
        byte[] impossibleHash = HashUtils.hexToBytes(IMPOSSIBLE_HASH_HEX);
        ProcessorCount cores = ProcessorCount.detect();
        int maxThreads = cores.threads();

        printHeader(codec, cores, csvPath);

        runCorrectnessChecks(maxThreads);
        runWarmup(codec, impossibleHash, maxThreads);
        runScalingBenchmark(codec, impossibleHash, maxThreads, csvPath);
        runCancellationBenchmark(codec, impossibleHash, maxThreads);
    }

    private static void printHeader(KeyspaceCodec codec, ProcessorCount cores, Path csvPath) {
        System.out.println("=========================================================================");
        System.out.println("  ENG-06: SHA-256 Cracker Engine Benchmark & Validation");
        System.out.println("=========================================================================");
        System.out.printf("  Java Version     : %s (%s)%n",
                System.getProperty("java.version"), System.getProperty("java.vm.name"));
        System.out.printf("  OS / Arch        : %s (%s)%n",
                System.getProperty("os.name"), System.getProperty("os.arch"));
        System.out.printf("  Max Threads      : %d (%s)%n", cores.threads(),
                cores.physical() ? "available physical cores" : "JVM fallback; physical core count unavailable");
        System.out.printf("  Keyspace Config  : N=%d, L=%d (%,d total)%n",
                codec.getN(), codec.getPasswordLength(), codec.getKeyspaceSize());
        System.out.printf("  Benchmark Slice  : %,d hashes x %d trials (median reported)%n",
                BENCHMARK_HASHES, TRIALS);
        System.out.printf("  CSV Output Path  : %s%n", csvPath.toAbsolutePath());
        System.out.println("=========================================================================\n");
    }

    private static void runCorrectnessChecks(int maxThreads) {
        System.out.println("[1/4] Correctness Sanity Checks (L=5)...");
        KeyspaceCodec smallCodec = new KeyspaceCodec(5);
        Sha256Hasher hasher = new Sha256Hasher();
        long size = smallCodec.getKeyspaceSize();

        long[] testIndices = {0L, size / 2L, size - 1L};
        try (ParallelCracker par = new ParallelCracker(smallCodec, maxThreads)) {
            for (long idx : testIndices) {
                String expected = smallCodec.indexToString(idx);
                String targetHex = hasher.hash(expected.getBytes(StandardCharsets.US_ASCII));
                SearchResult res = par.search(targetHex);

                if (!res.found() || !expected.equals(res.password()) || res.foundIndex() != idx) {
                    throw new AssertionError("Correctness check FAILED for '" + expected + "' at index " + idx);
                }
            }

            SearchResult miss = par.search(HashUtils.hexToBytes(IMPOSSIBLE_HASH_HEX), 0L, 1_000_000L);
            if (miss.found() || miss.cancelled() || miss.hashesComputed() != 1_000_000L) {
                throw new AssertionError("NOT_FOUND check FAILED: " + miss);
            }
        }
        System.out.println("      PASSED (start, mid, end, and NOT_FOUND verified).\n");
    }

    private static void runWarmup(KeyspaceCodec codec, byte[] impossibleHash, int maxThreads) {
        System.out.printf("[2/4] Warming up JVM (%,d hashes)...%n", WARMUP_HASHES);
        SequentialCracker seq = new SequentialCracker(codec);
        seq.search(impossibleHash, 0L, WARMUP_HASHES / 2);

        try (ParallelCracker par = new ParallelCracker(codec, maxThreads)) {
            par.search(impossibleHash, 0L, WARMUP_HASHES);
        }
        System.out.println("      Warmup complete.\n");
    }

    private static void runScalingBenchmark(
            KeyspaceCodec codec,
            byte[] impossibleHash,
            int maxThreads,
            Path csvPath
    ) {
        System.out.println("[3/4] Thread Scaling Benchmark...");
        List<Integer> threadCounts = buildThreadCounts(maxThreads);
        List<BenchmarkRow> rows = new ArrayList<>();

        SequentialCracker seq = new SequentialCracker(codec);
        SearchResult seqMedian = runMedianTrial(() -> seq.search(impossibleHash, 0L, BENCHMARK_HASHES));
        double baselineSec = seqMedian.elapsedSeconds();
        rows.add(new BenchmarkRow("1 (Sequential)", 1, seqMedian, 1.0, 100.0));

        for (int threads : threadCounts) {
            try (ParallelCracker par = new ParallelCracker(codec, threads)) {
                SearchResult parMedian = runMedianTrial(
                        () -> par.search(impossibleHash, 0L, BENCHMARK_HASHES)
                );
                double speedup = baselineSec / parMedian.elapsedSeconds();
                double efficiency = (speedup / threads) * 100.0;
                String label = (threads == 1) ? "1 (Parallel)" : String.valueOf(threads);
                rows.add(new BenchmarkRow(label, threads, parMedian, speedup, efficiency));
            }
        }

        System.out.println();
        System.out.printf("%-16s | %10s | %16s | %10s | %12s%n",
                "Threads (p)", "Time (s)", "Throughput", "Speedup", "Efficiency");
        System.out.println("-----------------+------------+------------------+------------+-------------");
        for (BenchmarkRow row : rows) {
            System.out.printf(Locale.US, "%-16s | %9.3fs | %11.2f M H/s | %9.2fx | %10.1f%%%n",
                    row.label(),
                    row.result().elapsedSeconds(),
                    row.result().hashesPerSecond() / 1_000_000.0,
                    row.speedup(),
                    row.efficiency());
        }

        writeCsv(csvPath, rows);
        System.out.println();
    }

    private static void writeCsv(Path csvPath, List<BenchmarkRow> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("mode,threads,hashes,time_sec,m_hashes_per_sec,speedup,efficiency_pct\n");
        for (BenchmarkRow row : rows) {
            sb.append(String.format(Locale.US, "%s,%d,%d,%.4f,%.2f,%.2f,%.1f%n",
                    row.label().contains("Sequential") ? "sequential" : "parallel",
                    row.threads(),
                    row.result().hashesComputed(),
                    row.result().elapsedSeconds(),
                    row.result().hashesPerSecond() / 1_000_000.0,
                    row.speedup(),
                    row.efficiency()));
        }

        try {
            Path parent = csvPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(csvPath, sb.toString(), StandardCharsets.UTF_8);
            System.out.println("\n      Saved CSV results to: " + csvPath.toAbsolutePath());
        } catch (IOException e) {
            System.err.println("\n      Failed to write CSV file: " + e.getMessage());
        }
    }

    private static void runCancellationBenchmark(KeyspaceCodec codec, byte[] impossibleHash, int maxThreads) {
        System.out.println("[4/4] ENG-05 Cooperative Cancellation Check...");
        Sha256Hasher hasher = new Sha256Hasher();

        try (ParallelCracker par = new ParallelCracker(codec, maxThreads)) {
            String firstPassword = codec.indexToString(0L);
            byte[] firstHash = HashUtils.hexToBytes(
                    hasher.hash(firstPassword.getBytes(StandardCharsets.US_ASCII))
            );
            SearchResult localStopRes = par.search(firstHash, 0L, codec.getKeyspaceSize());
            System.out.printf(Locale.US, "      Local early-stop  -> found=%s, pass='%s', hashes=%,d, time=%.2f ms%n",
                    localStopRes.found(),
                    localStopRes.password(),
                    localStopRes.hashesComputed(),
                    localStopRes.elapsedSeconds() * 1000.0);

            AtomicBoolean externalCancel = new AtomicBoolean(false);
            AtomicLong abortIssuedNanos = new AtomicLong(0L);

            Thread abortThread = new Thread(() -> {
                try {
                    Thread.sleep(250);
                    abortIssuedNanos.set(System.nanoTime());
                    externalCancel.set(true);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "abort-simulator");
            abortThread.start();

            SearchResult cancelRes = par.search(
                    impossibleHash, 0L, codec.getKeyspaceSize(), externalCancel
            );
            long stopDoneNanos = System.nanoTime();
            double stopLatencyMs = (stopDoneNanos - abortIssuedNanos.get()) / 1_000_000.0;

            System.out.printf(Locale.US, "      External ABORT    -> cancelled=%s, hashes=%,d, stopLatency=%.2f ms%n",
                    cancelRes.cancelled(),
                    cancelRes.hashesComputed(),
                    stopLatencyMs);
        }
        System.out.println("\nDone.");
    }

    private static SearchResult runMedianTrial(TrialSupplier supplier) {
        List<SearchResult> results = new ArrayList<>(TRIALS);
        for (int i = 0; i < TRIALS; i++) {
            results.add(supplier.run());
        }
        results.sort(Comparator.comparingLong(SearchResult::elapsedNanos));
        return results.get(TRIALS / 2);
    }

    private static List<Integer> buildThreadCounts(int maxThreads) {
        Set<Integer> counts = new TreeSet<>();
        for (int t = 1; t < maxThreads; t *= 2) {
            counts.add(t);
        }
        if (maxThreads >= 6) {
            counts.add(maxThreads / 2);
        }
        counts.add(maxThreads);
        return new ArrayList<>(counts);
    }

    @FunctionalInterface
    private interface TrialSupplier {
        SearchResult run();
    }

    private record BenchmarkRow(
            String label,
            int threads,
            SearchResult result,
            double speedup,
            double efficiency
    ) {}
}
