# Final project demo and submission

This guide follows Sections 2–9 of the course brief, `DS-Final-Project.md`, transcribed from `DS, Final Project(2).pdf`. The live demo and source code are worth 75%, and the two-page report is worth 25%. [Build and run](../README.md#build-and-run)

## Requirements review

| Brief | Status | Evidence |
| --- | --- | --- |
| §2 · Physical devices on a shared LAN or Wi-Fi | Team demo pending | Every member runs a Worker or the Coordinator on their own physical machine. VMs, Docker, WSL, and additional processes on one device do not count as separate evaluation nodes. |
| §3 · Configurable keyspace, dynamic chunks, and late joins | Implemented and checked over loopback | The Coordinator takes the target, alphabet, length, and chunk size. A second Worker joined a configured run after the first assignment and received work. |
| §3–4 · Parallel search over physical cores | Implemented, team measurements pending | Each search task has its own SHA-256 hasher. The Worker prints its detected core count or fallback. Verify the count and compare one thread with all physical cores on the test hardware. |
| §3–4 · Recover the exact unfinished chunk | Implemented and checked over loopback | `WorkerRecoveryTest` covers TCP disconnect, missed heartbeats, and an expired chunk lease while heartbeats continue. The physical fault-injection demo is pending. |
| §3–4 · Workers exit within one second of a match | Implemented and checked over loopback | `AbortWorkersTest` exercises cancellation during a search. Confirm actual Worker process exit times on the team LAN. |
| §7 · Course inputs | Four published cases passed over loopback | The instructor's length-6 stress target is provided during evaluation. |
| §9 · Two-page performance and architecture report | Pending team data | Record hardware, speedup charts, chunk-size tradeoffs, recovery, and cancellation. |
| §6 · Optional bonus features | Open | The live monitoring dashboard (+8%) and mobile Worker integration (+7%) are optional. |

The local checks used Java 21 on Linux and a build targeting Java 17. Windows and macOS have build instructions and core-detection paths. Include those systems in the team check if the team will use them.

## Course test vectors

All four published inputs use `abcdefghijklmnopqrstuvwxyz0123456789` with length `5`, for a total of `60,466,176` candidates. The example command uses a chunk size of `1000000`. Start a new Coordinator and new Workers for each row.

```text
java -cp sha256-cluster.jar CoordinatorMain 5000 SHA256_HEX abcdefghijklmnopqrstuvwxyz0123456789 5 1000000
java -cp sha256-cluster.jar WorkerMain COORDINATOR_LAN_IP 5000
```

Replace `SHA256_HEX` with a hash from the table. Run the first command on the Coordinator and the second on each Worker, replacing `COORDINATOR_LAN_IP` with the host's LAN IP. Use `-cp out` when running from compiled classes.

| Case | Target SHA-256 | Expected Coordinator output |
| --- | --- | --- |
| Lower bound | `ed968e840d10d2d313a870bc131a4e2c311d7ad09bdf32b3418147221f51a6e2` | `match=aaaaa index=0` |
| Medium | `4bb69746315810346f5e4262a0c4e3bc5ee6e609625c9afee2b32b9e06fbd75f` | `match=z9x2a index=43654176` |
| Upper bound | `fd5f56b40a79a385708428e7b32ab996a681080a166a2206e750eb4819186145` | `match=99999 index=60466175` |
| Exhaustion | `0000000000000000000000000000000000000000000000000000000000000000` | `status=NOT_FOUND` and clean exit |
| Cluster stress | Provided live by the instructor | Use length `6` for the multi-device and crash-recovery run. |

## Physical demo

1. Copy the same JAR to each physical device and connect them to the same LAN or Wi-Fi. Start the Coordinator first. On each Worker, check the startup thread count against that device's physical cores.
2. Run the published vectors. During a job long enough to observe, start one Worker, wait for its first `assigned` line, then start another Worker. Capture the Coordinator log showing the new Worker receiving a different range.
3. Use the exhaustion or stress run for fault injection. After an `assigned` line, force-stop that Worker process or disconnect its network while another Worker is available. Save the lost assignment, the `Requeued` line, and the surviving Worker's assignment. The start and end indices should match, and the attempt ID should change.
4. Run the medium or stress case with at least two Workers computing when the match arrives. Check for `ABORT sent to` and `stopped after ABORT` on the affected Workers. Measure from the match to the last affected Worker process exiting. Record the Coordinator's `Workers disconnected ... ms after ABORT` line as a separate TCP timing measurement. If the run finishes before a second Worker receives work, use a longer run.

Run the loopback checks before the team demo if you need to isolate protocol behavior from LAN connectivity. [Local recovery and cancellation tests](INTEGRATION.md#registration-retry-and-stop)

## Measurements for the two-page report

- Record the CPU model, physical core count, RAM, OS, Java version, and connection type of every device used in testing.
- Measure one search thread against all physical cores on a single device. The built-in benchmark prints median times and writes a CSV. Its output directory must exist.

  ```sh
  java -cp sha256-cluster.jar com.cracker.engine.BenchMark.EngineBenchmark local-benchmark.csv
  ```

- Use the same configured search inputs and chunk size to compare 1 laptop against 2, 3, and all `N` available physical devices. The exhaustion case gives every run the same 60,466,176 candidates. For the 1-laptop baseline, run both roles on that laptop. List which devices ran the Coordinator and the Workers for each configuration. Use the same timing interval, such as first assignment to `status=NOT_FOUND`, across repeated runs. Chart the speedup as one-device median time divided by each configuration's median time.
- Repeat a fixed cluster configuration with different chunk sizes. Compare how smaller chunks increase message traffic and how larger chunks can leave the cluster waiting on one slow final assignment. Record any lease expiry since it adds a repeat of the exact same range. Choose a demo chunk size the slowest Worker can complete comfortably inside the 30-second lease.
- Describe recovery and cancellation using the logs from the physical demo. Include a reassigned range with both attempt IDs and the measured time until the affected Worker processes exit.
