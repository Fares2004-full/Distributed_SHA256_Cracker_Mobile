# Android SHA-256 Worker

This is a native Android Studio app that implements **protocol v1** from the Java `Distributed_SHA256_Cracker` project. It is intended to be placed beside the existing Java project as `android-worker/`.

## What it does

- Connects to the existing Coordinator over TCP on the same Wi-Fi/LAN.
- Sends the existing `REGISTER` message and receives `REGISTERED`.
- Sends a `HEARTBEAT` every second.
- Receives `ASSIGN`, searches the numeric range with SHA-256 on a small thread pool, and sends the same `RESULT` message the desktop Worker sends.
- Honors Coordinator `ABORT` and `SHUTDOWN` signals.
- Runs as a foreground service with a partial wake lock while active, so the CPU is less likely to sleep when the screen turns off.

The Android app does not need the target hash or alphabet entered by the user. The Coordinator sends these in each `ASSIGN` message.

## Open and build

1. Install Android Studio and an Android SDK platform for API 35.
2. Open the `android-worker` folder in Android Studio (this folder, not the parent Java project).
3. Allow Gradle sync to finish. The project uses Android Gradle Plugin 8.7.3 and Java 17.
4. Connect an Android phone with USB debugging enabled, or build an APK and install it on both phones.
5. Both phones and the Coordinator computer must be on the same Wi-Fi/LAN. Guest Wi-Fi / client isolation can prevent devices from seeing each other.

## Run with the existing Coordinator

On the computer, find its LAN IPv4 address:

- Windows: `ipconfig` (use the IPv4 address of the active Wi-Fi adapter).
- Linux: `ip -br -4 address`.

Start the Coordinator from the existing project's root folder. For the built-in demo expecting two Workers:

```bash
java -cp out CoordinatorMain 5000 2
```

For a configured search, use the existing command format:

```bash
java -cp out CoordinatorMain 5000 SHA256_HEX abcdefghijklmnopqrstuvwxyz0123456789 5 1000000
```

Allow inbound TCP on port `5000` in the computer firewall (on a trusted private network only).

On **each** Android phone:

1. Open **SHA-256 Mobile Worker**.
2. Enter the Coordinator computer's LAN IPv4 address (not `127.0.0.1`).
3. Keep port `5000`.
4. Start with `1` CPU thread for the first test. Increase carefully only after checking phone temperature and battery drain.
5. Tap **CONNECT AS WORKER**. Keep the foreground notification visible while it works.

The two phones connect independently. The Coordinator should register each one and assign different chunks. The app shows connection, assignment, completion, and error status. Tap **STOP WORKER** to disconnect; the Coordinator can then requeue that Worker’s unfinished range.

## Important limits

- This implementation speaks the existing protocol v1; no changes to the Coordinator are required.
- It is a foreground service, not a permanent background daemon. Android/OEM battery management can still stop it. Keep the app notification visible and disable battery optimization for the app during a controlled demo if the phone offers that setting.
- SHA-256 searching is CPU intensive. Start with one thread, keep phones cool, and do not leave them charging in direct sunlight or unattended under heavy load.
- The Coordinator's existing chunk lease is 30 seconds. Choose a chunk size that each phone can finish comfortably within that lease; a phone that is too slow may lose its lease and have the chunk reissued.
- Test first with a small, known search before running the full course keyspace.
- The project is supplied as source. A signed/release APK has not been built here because Android SDK/Gradle build tools and physical Android devices are not available in this environment.

## Protocol compatibility

Wire framing: four-byte big-endian payload length followed by payload. Payload version is `1`. Message types and fields match `docs/INTEGRATION.md` in the desktop project:

- `REGISTER` (1), `REGISTERED` (2), `HEARTBEAT` (3)
- `ASSIGN` (4), `RESULT` (5), `ABORT` (6), `SHUTDOWN` (7)

The Android app advertises the selected worker thread count in `REGISTER`, and uses that count for its local search pool.
