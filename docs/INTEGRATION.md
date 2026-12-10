# Coordinator and Worker integration

| Component | Role |
| --- | --- |
| `CoordinatorMain`, `SearchJob`, `CoordinatorListener` | Start the job, create numeric ranges, assign work, validate results, and track Workers and deadlines. |
| `WorkerMain`, `WorkerConnection` | Register on a TCP connection, send heartbeats, run assignments, and handle stop messages. |
| `ParallelCracker` | Divide a range across an executor pool. Each search task creates its own SHA-256 hasher and checks a shared cancellation flag every 4,096 candidates. |
| `MessageCodec`, `TcpServer`, `TcpClient` | Encode application messages and deliver them as length-prefixed TCP frames. |

The Worker runs the search separately from the socket reader so the reader can receive an `ABORT` during computation. [Build and startup instructions](../README.md#build-and-run) · [TCP transport API](NETWORKING.md)

## Run a configured search

Pass the TCP port, SHA-256 hex digest, alphabet, candidate length, and chunk size in that order. This is the lower-bound case from the assignment.

```sh
java -cp out CoordinatorMain 5000 ed968e840d10d2d313a870bc131a4e2c311d7ad09bdf32b3418147221f51a6e2 abcdefghijklmnopqrstuvwxyz0123456789 5 1000000
```

Start a Worker after the Coordinator prints its port. Use the Coordinator's LAN IP when running on a different device.

```sh
java -cp out WorkerMain 127.0.0.1 5000
```

The first range is `[0, 1000000)`. The expected result is `status=FOUND` and `match=aaaaa index=0`. The Coordinator generates chunks from `[0, N^L)` in alphabet order and gives the next available range to an idle Worker. A Worker can join while a job is running. Configured mode starts with the first available Worker.

The alphabet accepts unique printable ASCII characters. The length and chunk size must be positive, and `N^L` must fit in a signed Java `long`.

## Registration, retry, and stop

1. The Worker sends `REGISTER`. The Coordinator replies with `REGISTERED`, then sends an `ASSIGN` if work is available. Each Worker holds at most one active assignment.
2. The Worker sends `HEARTBEAT` once a second. The Coordinator removes it when TCP reports a disconnect or after four seconds without a heartbeat. Every dispatched chunk also has a fixed 30-second lease. Heartbeats leave that deadline fixed. The Coordinator checks timeouts roughly every 250 ms.
3. If a Worker is lost, the Coordinator puts its exact range back at the front of the queue with a new attempt ID. For example, `[20, 30)` on attempt `7` can be reissued as `[20, 30)` on attempt `8`. This retry begins at index `20`. A `RESULT` must come from the connection holding the current range and match both its chunk ID and attempt ID. A mismatched result from a live Worker closes that connection and requeues any active assignment.
4. After verifying a match, the Coordinator queues `ABORT` for Workers still computing and `SHUTDOWN` for the finder and idle Workers. The Worker receiving `ABORT` sets its cancellation flag and closes after the search stops. The Coordinator waits up to one second from dispatch for the Workers to disconnect. If the full range is exhausted, the Coordinator sends `SHUTDOWN` and prints `status=NOT_FOUND`.

Check recovery and cancellation from the project root after compiling.

```sh
java -cp out WorkerRecoveryTest
java -cp out AbortWorkersTest
```

`WorkerRecoveryTest` covers TCP disconnect, missing heartbeats, and an expired lease with heartbeats still arriving. `AbortWorkersTest` exercises cancellation while another Worker is computing. The Coordinator's disconnect log measures from sending `ABORT` to TCP closure. The physical demo measures from the match to the other Worker processes exiting. [Physical demo procedure](SUBMISSION.md#physical-demo)

## Worker thread count

The default count is capped by the processors available to the JVM. Linux counts distinct cores among the CPUs the process can use, macOS queries `hw.physicalcpu`, and Windows sums `Win32_Processor.NumberOfCores` across sockets. If a platform query fails, the Worker prints that it is using the JVM processor-count fallback. An explicit third argument to `WorkerMain` sets the thread count.

## Application protocol v1

The TCP frame starts with a four-byte payload length. The payload starts with a one-byte version (`1`) and a one-byte message type. Integers are signed and big-endian. Strings use a four-byte byte count followed by that many UTF-8 bytes. A digest occupies 32 bytes.

| Type | Direction | Remaining fields in wire order |
| --- | --- | --- |
| `1 REGISTER` | Worker → Coordinator | `int threads` |
| `2 REGISTERED` | Coordinator → Worker | `long workerId` |
| `3 HEARTBEAT` | Worker → Coordinator | None. The connection identifies the Worker. |
| `4 ASSIGN` | Coordinator → Worker | `long attemptId`, `long startInclusive`, `long endExclusive`, digest, alphabet string, `int length` |
| `5 RESULT` | Worker → Coordinator | `long chunkId`, `long attemptId`, one-byte outcome, `long hashesComputed`, `long elapsedNanos`. For `FOUND`, add `long matchIndex` and a match string. |
| `6 ABORT` | Coordinator → Worker | None |
| `7 SHUTDOWN` | Coordinator → Worker | None |

The chunk ID is the assignment's starting index. The outcome values are `1 FOUND`, `2 NOT_FOUND`, `3 CANCELED`, and `4 FAILED`. An active chunk reporting `NOT_FOUND` must account for its entire range. In a configured job, a live Worker's `CANCELED` or `FAILED` result ends the job with an error. The Coordinator requeues unfinished work on disconnect or timeout.


## Android mobile Workers (two phones)

A native Android Studio client is included in [`android-worker/`](../android-worker/README.md). It implements the same protocol v1 as `WorkerMain`: length-prefixed TCP frames, `REGISTER`/`REGISTERED`, one-second `HEARTBEAT`, `ASSIGN`/`RESULT`, and `ABORT`/`SHUTDOWN`. The Coordinator does not need a separate mobile protocol or code path.

1. Open `android-worker/` in Android Studio and build/install the app on both Android phones.
2. Put both phones and the Coordinator computer on the same Wi-Fi/LAN.
3. Start `CoordinatorMain` on the computer, allowing inbound TCP on the chosen port (default `5000`) through the private-network firewall.
4. On each phone, enter the computer's LAN IPv4 address and port, then connect. Do not enter `127.0.0.1` on a phone; that address refers to the phone itself.
5. Start with one CPU thread per phone and a modest chunk size. Increase threads only while monitoring heat and battery.

See [`android-worker/README.md`](../android-worker/README.md) for Android Studio setup, run instructions, and operational limits.
