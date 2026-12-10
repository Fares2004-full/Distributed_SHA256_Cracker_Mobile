package com.cracker.engine;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean; // [ENG-05]

public final class ParallelCracker implements AutoCloseable {

    private static final long CANCEL_CHECK_MASK = 4_095L; // [ENG-05] check every 4096 hashes

    private final KeyspaceCodec codec;
    private final int threadCount;
    private final ExecutorService executor;

    public ParallelCracker(KeyspaceCodec codec) {
        this(codec, Runtime.getRuntime().availableProcessors());
    }

    public ParallelCracker(KeyspaceCodec codec, int threadCount) {
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        if (threadCount <= 0) {
            throw new IllegalArgumentException("threadCount must be positive, got " + threadCount);
        }
        this.threadCount = threadCount;
        this.executor = Executors.newFixedThreadPool(threadCount);
    }

    public int threadCount() {
        return threadCount;
    }

    public SearchResult search(String targetHex) {
        byte[] targetHash = HashUtils.hexToBytes(targetHex);
        return search(targetHash, 0L, codec.getKeyspaceSize(), new AtomicBoolean(false)); // [ENG-05]
    }

    public SearchResult search(byte[] targetHash, long startInclusive, long endExclusive) {
        return search(targetHash, startInclusive, endExclusive, new AtomicBoolean(false)); // [ENG-05]
    }

    // [ENG-05] Main search method with external cancellation support
    public SearchResult search(
            byte[] targetHash,
            long startInclusive,
            long endExclusive,
            AtomicBoolean externalCancel
    ) {
        Objects.requireNonNull(targetHash, "targetHash must not be null");
        Objects.requireNonNull(externalCancel, "externalCancel must not be null"); // [ENG-05]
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

        long startTime = System.nanoTime();

        // [ENG-05] Exit immediately if already cancelled before starting
        if (externalCancel.get()) {
            return SearchResult.cancelled(0L, System.nanoTime() - startTime);
        }

        long totalCandidates = endExclusive - startInclusive;
        if (totalCandidates == 0) {
            return SearchResult.notFound(0L, System.nanoTime() - startTime);
        }

        int activeWorkers = (int) Math.min(threadCount, totalCandidates);
        long baseChunk = totalCandidates / activeWorkers;
        long remainder = totalCandidates % activeWorkers;

        AtomicBoolean localStop = new AtomicBoolean(false); // [ENG-05]
        List<Callable<WorkerOutcome>> tasks = new ArrayList<>(activeWorkers);
        long currentStart = startInclusive;

        for (int i = 0; i < activeWorkers; i++) {
            long subSize = baseChunk + (i < remainder ? 1L : 0L);
            long subStart = currentStart;
            long subEnd = currentStart + subSize;
            currentStart = subEnd;

            // [ENG-05] Pass both cancellation flags to each worker
            tasks.add(() -> runSlice(targetHash, subStart, subEnd, localStop, externalCancel));
        }

        try {
            List<Future<WorkerOutcome>> futures = executor.invokeAll(tasks);

            long totalHashes = 0L;
            String foundPassword = null;
            long foundIndex = -1L;
            boolean anyCancelled = false; // [ENG-05]

            for (Future<WorkerOutcome> future : futures) {
                WorkerOutcome outcome = future.get();
                totalHashes += outcome.hashesComputed();
                if (outcome.found() && foundPassword == null) {
                    foundPassword = outcome.password();
                    foundIndex = outcome.foundIndex();
                }
                if (outcome.cancelled()) { // [ENG-05]
                    anyCancelled = true;
                }
            }

            long totalTime = System.nanoTime() - startTime;
            
            if (foundPassword != null) {
                return SearchResult.found(foundPassword, foundIndex, totalHashes, totalTime);
            }
            
            if (anyCancelled) { // [ENG-05]
                return SearchResult.cancelled(totalHashes, totalTime);
            } 

            return SearchResult.notFound(totalHashes, totalTime);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Parallel search was interrupted", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Worker task failed during parallel search", e.getCause());
        }finally{
            localStop.set(true);
        }
    }

   private WorkerOutcome runSlice(
        byte[] targetHash,
        long subStart,
        long subEnd,
        AtomicBoolean localStop,
        AtomicBoolean externalCancel
) {
    Sha256Hasher hasher = new Sha256Hasher();
    int[] digits = new int[codec.getPasswordLength()];
    byte[] candidateBuffer = new byte[codec.getPasswordLength()];
    long localHashes = 0L;

    codec.initState(subStart, digits, candidateBuffer); 

    for (long idx = subStart; idx < subEnd; idx++) {
        if ((localHashes & CANCEL_CHECK_MASK) == 0L && (localStop.get() || externalCancel.get())) {
            return new WorkerOutcome(false, true, null, -1L, localHashes);
        }

        localHashes++;
        if (hasher.hashAndMatch(candidateBuffer, targetHash)) {
            localStop.set(true);
            String match = new String(candidateBuffer, StandardCharsets.US_ASCII);
            return new WorkerOutcome(true, false, match, idx, localHashes);
        }

        if (idx + 1 < subEnd) {
            codec.increment(digits, candidateBuffer); 
        }
    }

    return new WorkerOutcome(false, false, null, -1L, localHashes);
}

    @Override
    public void close() {
        executor.shutdown();
    }

    private record WorkerOutcome(
            boolean found,
            boolean cancelled, // [ENG-05]
            String password,
            long foundIndex,
            long hashesComputed
    ) {}

} 

