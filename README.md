# Distributed SHA-256 Cracker

`CoordinatorMain` divides a search into numeric ranges. Each `WorkerMain` connects over TCP, searches its own range using a local thread pool, and returns a result.

## Build and run

Use JDK 17 or later and run the commands from the project root. No Maven or Gradle setup is needed.

**Linux or macOS**

```bash
mkdir -p out
find src -name '*.java' -print0 | xargs -0 javac --release 17 -d out
```

**Windows PowerShell**

```powershell
New-Item -ItemType Directory -Force -Path out | Out-Null
$sources = Get-ChildItem -Path src -Recurse -File -Filter '*.java' | ForEach-Object { $_.FullName }
javac --release 17 -d out $sources
```

### Try the `bb` demo on one device

Open two terminals. Start the Coordinator in the first, wait for the listening message, then start the Worker in the second.

```sh
java -cp out CoordinatorMain 5000 1
```

```sh
java -cp out WorkerMain 127.0.0.1 5000
```

The Coordinator prints `status=FOUND` and `match=bb index=3`. For a single-terminal smoke test, run `java -cp out Main`.

### Run on separate devices

1. Build on each device, or build once and copy the same JAR to every device. Each device running the JAR needs Java 17 or later.

   ```sh
   jar --create --file sha256-cluster.jar -C out .
   ```

2. Connect all devices to the same LAN or Wi-Fi. Start the Coordinator on one of them. This demo expects two Workers, one on each of two other devices.

   ```sh
   java -cp sha256-cluster.jar CoordinatorMain 5000 2
   ```

3. Run this on each Worker device. Replace `192.168.1.20` with the Coordinator's actual LAN IP. When running from compiled classes, use `-cp out`.

   ```sh
   java -cp sha256-cluster.jar WorkerMain 192.168.1.20 5000
   ```

The first Worker to register takes `[0, 2)` and checks `aa`, `ab`. The second takes `[2, 4)` and checks `ba`, `bb`. Restart the Coordinator for each new job. For the assignment's inputs and a dynamically sized cluster, use [configured search](docs/INTEGRATION.md#run-a-configured-search).

The Worker prints its thread count at startup. With no override, it uses the available physical core count when detection succeeds. Append `1` to run a single-threaded comparison.

### If a Worker cannot connect

| Message | Check |
| --- | --- |
| `no route to host` | Confirm the Coordinator's current LAN IP and that the devices can reach each other on the same network. Use `127.0.0.1` only when both programs are on the same device. |
| Connection refused or timed out | Check that the Coordinator is still running on the requested port and its firewall allows inbound TCP on that port. The `bb` demo closes after it finishes or after two minutes without a result. |
| Coordinator cannot listen | Choose a free port and use the same port in every Worker command. |

Find the Coordinator's LAN IP using `ip -br -4 address` on Linux, `ipconfig` on Windows, or Network settings on macOS.

## Project guides

- [Course test vectors, physical demo, and report checklist](docs/SUBMISSION.md)
- [Coordinator and Worker flow, configured search, and protocol](docs/INTEGRATION.md)
- [TCP transport API](docs/NETWORKING.md)
