
package com.distributedcracker.mobileworker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class WorkerService extends Service {

    public static final String ACTION_START = "worker.START";
    public static final String ACTION_STOP = "worker.STOP";
    public static final String ACTION_STATUS = "worker.STATUS";

    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_HOST = "host";
    public static final String EXTRA_PORT = "port";
    public static final String EXTRA_THREADS = "threads";

    private static final String CHANNEL_ID = "sha256_worker";
    private static final int NOTIFICATION_ID = 42;
    private static final int MAX_FRAME_SIZE = 16 * 1024 * 1024;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean cancelCurrent = new AtomicBoolean(false);

    private final BlockingQueue<byte[]> assignments =
            new ArrayBlockingQueue<>(1);

    private final Object outputLock = new Object();

    private volatile Socket socket;
    private volatile DataInputStream input;
    private volatile DataOutputStream output;
    private volatile ScheduledExecutorService heartbeat;
    private volatile PowerManager.WakeLock wakeLock;
    private volatile Thread workerThread;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {

        if (intent == null) {
            return START_NOT_STICKY;
        }

        if (ACTION_STOP.equals(intent.getAction())) {
            stopWorker("Stopped by user");
            return START_NOT_STICKY;
        }

        if (ACTION_START.equals(intent.getAction())
                && running.compareAndSet(false, true)) {

            String host = intent.getStringExtra(EXTRA_HOST);
            int port = intent.getIntExtra(EXTRA_PORT, 5000);
            int threads = intent.getIntExtra(EXTRA_THREADS, 1);

            startForeground(
                    NOTIFICATION_ID,
                    notification("Connecting to " + host)
            );

            acquireWakeLock();

            workerThread = new Thread(
                    () -> runWorker(host, port, threads),
                    "mobile-worker-main"
            );

            workerThread.start();
        }

        return START_NOT_STICKY;
    }

    private void runWorker(String host, int port, int threads) {

        try {

            status("Connecting to " + host + ":" + port);

            Socket s = new Socket();
            socket = s;

            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(host, port), 5000);

            input = new DataInputStream(s.getInputStream());
            output = new DataOutputStream(s.getOutputStream());

            send(framePayload(register(threads)));

            byte[] registered = readFrame(input);

            ByteBuffer reg = body(registered, 2, 10);

            if (Byte.toUnsignedInt(registered[1]) != 2
                    || reg.getLong() <= 0) {
                throw new IOException(
                        "Coordinator returned an invalid REGISTERED response"
                );
            }

            status("Connected and registered. Waiting for assignments.");
            updateNotification("Connected — waiting for work");

            heartbeat = Executors.newSingleThreadScheduledExecutor();

            heartbeat.scheduleAtFixedRate(() -> {
                try {
                    send(message(3));
                } catch (Exception e) {
                    stopWorker("Heartbeat failed: " + e.getMessage());
                }
            }, 1, 1, TimeUnit.SECONDS);

            Thread reader = new Thread(
                    this::readCoordinator,
                    "mobile-worker-reader"
            );

            reader.start();

            while (running.get()) {

                byte[] payload = assignments.poll(
                        500,
                        TimeUnit.MILLISECONDS
                );

                if (payload == null) {
                    continue;
                }

                if (!running.get()) {
                    break;
                }

                processAssignment(payload, threads);
            }

            reader.join(1500);

        } catch (Exception e) {

            if (running.get()) {
                status("Worker error: " + e.getMessage());
            }

        } finally {

            running.set(false);

            closeNetwork();
            releaseWakeLock();

            status("Disconnected");

            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    private void readCoordinator() {

        try {

            while (running.get()) {

                byte[] payload = readFrame(input);

                if (payload.length < 2 || payload[0] != 1) {
                    throw new IOException("Unsupported protocol message");
                }

                int type = Byte.toUnsignedInt(payload[1]);

                if (type == 4) {

                    if (!assignments.offer(payload)) {
                        throw new IOException(
                                "Received another assignment while busy"
                        );
                    }

                    status(
                            "Assignment received. Preparing parallel search."
                    );

                } else if (type == 6) {

                    cancelCurrent.set(true);
                    running.set(false);
                    assignments.clear();

                    status(
                            "Coordinator sent ABORT. Stopping computation."
                    );

                    break;

                } else if (type == 7) {

                    cancelCurrent.set(true);
                    running.set(false);
                    assignments.clear();

                    status("Coordinator sent SHUTDOWN.");

                    break;

                } else {

                    throw new IOException(
                            "Unexpected Coordinator message type: " + type
                    );
                }
            }

        } catch (EOFException e) {

            if (running.get()) {
                status("Coordinator closed the connection.");
            }

            running.set(false);

        } catch (Exception e) {

            if (running.get()) {
                status("Network reader error: " + e.getMessage());
            }

            running.set(false);
        }
    }

    private void processAssignment(byte[] payload, int threads)
            throws Exception {

        Assignment task = decodeAssignment(payload);

        cancelCurrent.set(false);

        status(
                "Searching range [" + task.start + ", " + task.end + ")"
        );

        updateNotification(
                "Searching range " + task.start + "–" + task.end
        );

        long started = System.nanoTime();

        int activeThreads = (int) Math.max(
                1,
                Math.min(threads, task.end - task.start)
        );

        AtomicBoolean localStop = new AtomicBoolean(false);

        ExecutorService pool =
                Executors.newFixedThreadPool(activeThreads);

        long checked = 0;
        long foundIndex = -1;
        String found = null;

        try {

            List<Callable<SliceResult>> work =
                    new java.util.ArrayList<>();

            long total = task.end - task.start;
            long base = total / activeThreads;
            long remainder = total % activeThreads;

            long cursor = task.start;

            for (int i = 0; i < activeThreads; i++) {

                long size = base + (i < remainder ? 1 : 0);

                long sliceStart = cursor;
                long sliceEnd = cursor + size;

                cursor = sliceEnd;

                work.add(
                        () -> searchSlice(
                                task,
                                sliceStart,
                                sliceEnd,
                                localStop
                        )
                );
            }

            List<Future<SliceResult>> results =
                    pool.invokeAll(work);

            for (Future<SliceResult> future : results) {

                SliceResult slice = future.get();

                checked += slice.checked;

                if (slice.found != null && found == null) {
                    found = slice.found;
                    foundIndex = slice.index;
                }
            }

        } finally {

            localStop.set(true);
            pool.shutdownNow();
        }

        long elapsed = System.nanoTime() - started;

        if (!running.get() || cancelCurrent.get()) {
            return;
        }

        int outcome = found == null ? 2 : 1;

        ByteBuffer result = ByteBuffer.allocate(
                found == null
                        ? 35
                        : 35 + 8 + 4
                        + found.getBytes(StandardCharsets.UTF_8).length
        ).order(ByteOrder.BIG_ENDIAN);

        result.put((byte) 1)
                .put((byte) 5)
                .putLong(task.start)
                .putLong(task.attempt)
                .put((byte) outcome)
                .putLong(checked)
                .putLong(elapsed);

        if (found != null) {

            byte[] matchBytes =
                    found.getBytes(StandardCharsets.UTF_8);

            result.putLong(foundIndex);
            result.putInt(matchBytes.length);
            result.put(matchBytes);
        }

        send(result.array());

        status(
                found == null
                        ? "Range completed: " + checked + " hashes checked."
                        : "Match found: " + found
        );

        updateNotification(
                found == null
                        ? "Range completed; waiting for more work"
                        : "Match found; coordinator notified"
        );
    }

    private SliceResult searchSlice(
            Assignment task,
            long from,
            long to,
            AtomicBoolean localStop
    ) throws Exception {

        MessageDigest digest =
                MessageDigest.getInstance("SHA-256");

        byte[] candidate = candidateAt(
                from,
                task.alphabet,
                task.length
        );

        int[] digits = digitsAt(
                from,
                task.alphabet.length(),
                task.length
        );

        long checked = 0;

        for (long index = from; index < to; index++) {

            if ((checked & 4095L) == 0L
                    && (localStop.get()
                    || cancelCurrent.get()
                    || !running.get())) {

                return new SliceResult(checked, -1, null);
            }

            byte[] actual = digest.digest(candidate);

            checked++;

            if (Arrays.equals(actual, task.digest)) {

                localStop.set(true);

                return new SliceResult(
                        checked,
                        index,
                        new String(
                                candidate,
                                StandardCharsets.US_ASCII
                        )
                );
            }

            if (index + 1 < to) {
                increment(digits, candidate, task.alphabet);
            }
        }

        return new SliceResult(checked, -1, null);
    }

    private void send(byte[] payload) throws IOException {

        DataOutputStream out = output;

        if (out == null) {
            throw new IOException("Not connected");
        }

        synchronized (outputLock) {

            out.writeInt(payload.length);
            out.write(payload);
            out.flush();
        }
    }

    private static byte[] readFrame(DataInputStream in)
            throws IOException {

        int size = in.readInt();

        if (size < 2 || size > MAX_FRAME_SIZE) {
            throw new IOException("Invalid frame length: " + size);
        }

        byte[] payload = new byte[size];

        in.readFully(payload);

        return payload;
    }

    private static byte[] register(int threads) {

        return ByteBuffer.allocate(6)
                .order(ByteOrder.BIG_ENDIAN)
                .put((byte) 1)
                .put((byte) 1)
                .putInt(threads)
                .array();
    }

    private static byte[] message(int type) {
        return new byte[]{1, (byte) type};
    }

    private static ByteBuffer body(
            byte[] payload,
            int type,
            int expectedLength
    ) throws IOException {

        if (payload.length != expectedLength
                || payload[0] != 1
                || Byte.toUnsignedInt(payload[1]) != type) {

            throw new IOException(
                    "Invalid response from Coordinator"
            );
        }

        ByteBuffer buffer = ByteBuffer.wrap(payload)
                .order(ByteOrder.BIG_ENDIAN);

        buffer.position(2);

        return buffer.slice().order(ByteOrder.BIG_ENDIAN);
    }

    private static byte[] framePayload(byte[] payload) {
        return payload;
    }

    private static Assignment decodeAssignment(byte[] p)
            throws IOException {

        if (p.length < 2 + 24 + 32 + 4 + 1 + 4
                || p[0] != 1
                || Byte.toUnsignedInt(p[1]) != 4) {

            throw new IOException("Invalid ASSIGN payload");
        }

        ByteBuffer b = ByteBuffer.wrap(p)
                .order(ByteOrder.BIG_ENDIAN);

        b.position(2);

        long attempt = b.getLong();
        long start = b.getLong();
        long end = b.getLong();

        byte[] digest = new byte[32];
        b.get(digest);

        int alphabetLength = b.getInt();

        if (alphabetLength <= 0
                || alphabetLength > b.remaining() - 4) {

            throw new IOException("Invalid alphabet length");
        }

        byte[] alphabetBytes = new byte[alphabetLength];
        b.get(alphabetBytes);

        String alphabet = new String(
                alphabetBytes,
                StandardCharsets.UTF_8
        );

        int length = b.getInt();

        if (b.hasRemaining()
                || attempt <= 0
                || start < 0
                || end <= start
                || length <= 0
                || alphabet.isEmpty()) {

            throw new IOException("Invalid assignment fields");
        }

        if (alphabet.length() > 126) {
            throw new IOException("Alphabet is too large");
        }

        return new Assignment(
                attempt,
                start,
                end,
                digest,
                alphabet,
                length
        );
    }

    private static byte[] candidateAt(
            long index,
            String alphabet,
            int length
    ) {

        byte[] candidate = new byte[length];

        long value = index;

        for (int i = length - 1; i >= 0; i--) {

            candidate[i] = (byte) alphabet.charAt(
                    (int) (value % alphabet.length())
            );

            value /= alphabet.length();
        }

        return candidate;
    }

    private static int[] digitsAt(
            long index,
            int base,
            int length
    ) {

        int[] digits = new int[length];

        long value = index;

        for (int i = length - 1; i >= 0; i--) {

            digits[i] = (int) (value % base);

            value /= base;
        }

        return digits;
    }

    private static void increment(
            int[] digits,
            byte[] candidate,
            String alphabet
    ) {

        for (int i = digits.length - 1; i >= 0; i--) {

            digits[i]++;

            if (digits[i] < alphabet.length()) {

                candidate[i] =
                        (byte) alphabet.charAt(digits[i]);

                return;
            }

            digits[i] = 0;

            candidate[i] =
                    (byte) alphabet.charAt(0);
        }
    }

    private void stopWorker(String reason) {

        if (running.getAndSet(false)) {

            cancelCurrent.set(true);
            assignments.clear();

            status(reason);

            closeNetwork();

            if (heartbeat != null) {
                heartbeat.shutdownNow();
            }

            if (workerThread == null
                    || workerThread == Thread.currentThread()) {

                stopSelf();
            }
        }
    }

    private void closeNetwork() {

        if (heartbeat != null) {
            heartbeat.shutdownNow();
        }

        try {

            if (socket != null) {
                socket.close();
            }

        } catch (IOException ignored) {
        }
    }

    private void acquireWakeLock() {

        PowerManager pm =
                (PowerManager) getSystemService(POWER_SERVICE);

        wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "sha256worker:compute"
        );

        wakeLock.acquire(4 * 60 * 60 * 1000L);
    }

    private void releaseWakeLock() {

        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    private Notification notification(String text) {

        createChannel();

        Notification.Builder b =
                Build.VERSION.SDK_INT >= 26
                        ? new Notification.Builder(this, CHANNEL_ID)
                        : new Notification.Builder(this);

        return b.setContentTitle("SHA-256 Mobile Worker")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(String text) {

        NotificationManager manager =
                (NotificationManager) getSystemService(
                        NOTIFICATION_SERVICE
                );

        manager.notify(
                NOTIFICATION_ID,
                notification(text)
        );
    }

    private void createChannel() {

        if (Build.VERSION.SDK_INT >= 26) {

            NotificationManager manager =
                    (NotificationManager) getSystemService(
                            NOTIFICATION_SERVICE
                    );

            manager.createNotificationChannel(
                    new NotificationChannel(
                            CHANNEL_ID,
                            "SHA-256 Worker",
                            NotificationManager.IMPORTANCE_LOW
                    )
            );
        }
    }

    private void status(String message) {

        Intent i = new Intent(ACTION_STATUS);

        i.setPackage(getPackageName());

        i.putExtra(
                EXTRA_STATUS,
                "Status: " + message
        );

        sendBroadcast(i);
    }

    @Override
    public void onDestroy() {

        stopWorker("Service destroyed");

        releaseWakeLock();

        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static final class SliceResult {

        final long checked;
        final long index;
        final String found;

        SliceResult(long c, long i, String f) {
            checked = c;
            index = i;
            found = f;
        }
    }

    private static final class Assignment {

        final long attempt;
        final long start;
        final long end;
        final byte[] digest;
        final String alphabet;
        final int length;

        Assignment(
                long a,
                long s,
                long e,
                byte[] d,
                String alpha,
                int l
        ) {

            attempt = a;
            start = s;
            end = e;
            digest = d;
            alphabet = alpha;
            length = l;
        }
    }
}
