# Networking Module — Detailed Technical Documentation

## 1. Purpose and responsibility boundary

The Networking module is the project's transport layer. It establishes TCP connections and transfers complete application messages as `byte[]` payloads.

`MessageCodec` interprets the payload. The Coordinator and Worker use those messages to register, assign work, report results, and stop a search. [Application protocol and integration](INTEGRATION.md)

### Main data flow

**Server side**

```text
Remote TCP peer
      │ framed bytes
      ▼
TcpServer.acceptLoop()
      │ accepted Socket
      ▼
Connection
  ├── reader thread ── FrameCodec.readFrame() ── MessageListener.onMessage()
  └── writer thread ◀─ sendQueue ◀────────────── connection.send(payload)
```

**Client side**

```text
Application ── TcpClient.start() ── TCP Socket ── Connection
Application ── TcpClient.send(bytes) ── sendQueue ── writer thread ── server
Application ◀─ MessageListener.onMessage() ◀─ reader thread ◀─ server
```

## 2. Package and source files

All production classes are in package `networking`.

| File | Kind | Responsibility |
|---|---|---|
| `NetworkComponent.java` | Interface | Local start/stop lifecycle shape for resource-owning network components. |
| `MessageListener.java` | Interface | Callback contract for incoming messages and disconnect events. |
| `FrameCodec.java` | Utility | Encodes and decodes length-prefixed TCP frames. |
| `Connection.java` | Class | Owns one connected socket, its streams, send queue, and reader/writer threads. |
| `TcpServer.java` | Class | Binds a server port, accepts sockets, and creates one `Connection` per client. |
| `TcpClient.java` | Class | Connects to a server and delegates message transport to a `Connection`. |

## 3. Public API — inputs and outputs

In this document, **output** means the Java return value and/or observable side effect. Asynchronous callbacks are called out separately.

### 3.1 `NetworkComponent`

```java
public interface NetworkComponent {
    void start() throws Exception;
    void stop() throws Exception;
}
```

| Method | Input | Return/output | Errors / behavior |
|---|---|---|---|
| `start()` | None | `void`; starts the component's resources. | Declares `Exception`; concrete implementations may throw more specific exceptions. |
| `stop()` | None | `void`; releases the component's resources. | Declares `Exception`; implementations are intended to make repeated stop calls safe. |

`TcpServer` and `TcpClient` implement this transport lifecycle interface.

### 3.2 `MessageListener`

```java
public interface MessageListener {
    void onMessage(Connection connection, byte[] payload);
    void onDisconnect(Connection connection, IOException cause);
}
```

| Callback | Input | Return/output | When it runs |
|---|---|---|---|
| `onMessage` | The `Connection` that received the message and its complete payload bytes. | `void`; application code handles the payload. | On that connection's reader thread, once a complete frame has been read. |
| `onDisconnect` | The connection and an optional `IOException`. | `void`; application code can update state or log the event. | When the connection's read or write loop detects termination/failure. |

`cause == null` is used for a clean end-of-stream (`EOFException`). A non-null cause indicates an I/O failure. The callback is not a remote application acknowledgement. Keep callback work short and thread-safe.

### 3.3 `FrameCodec`

Constants:

```java
public static final int MAX_FRAME_SIZE = 16 * 1024 * 1024;
```

#### `writeFrame(OutputStream out, byte[] payload)`

- **Input:** an open `OutputStream` and one payload as a `byte[]`.
- **Output:** `void`; writes a four-byte big-endian integer containing `payload.length`, followed by the payload, then flushes the stream.
- **Errors:** `IOException` if the payload exceeds 16 MiB or the underlying stream fails.
- **Example:** payload bytes `[0x41, 0x42, 0x43]` are written as `[00 00 00 03 41 42 43]`.

#### `readFrame(InputStream in)`

- **Input:** an `InputStream` positioned at the beginning of a frame.
- **Output:** one `byte[]` containing exactly the payload bytes; the length header is not included.
- **Blocking behavior:** blocks until the full header and declared payload have arrived.
- **Errors:** `EOFException` if the stream ends before the complete header or payload arrives; `IOException` if the length is negative, exceeds 16 MiB, or the stream otherwise fails.

`DataInputStream.readFully()` handles partial TCP reads. One call to `readFrame()` returns one application message, even if TCP delivered the bytes in multiple packets or several frames are buffered together.

### 3.4 `Connection`

Constructor:

```java
public Connection(Socket socket, MessageListener listener) throws IOException
```

- **Input:** an already-connected `Socket` and a non-null application listener (the current implementation does not explicitly validate null arguments).
- **Output:** a `Connection` wrapping the socket and buffered input/output streams. It does not begin its reader/writer loops until `start()` is called.
- **Error:** `IOException` if obtaining the socket streams fails.

Methods:

| Method | Input | Return/output | Notes |
|---|---|---|---|
| `start()` | None | `void`; starts one daemon reader thread and one daemon writer thread. | Synchronized and guarded against duplicate start while already running. |
| `send(byte[] payload)` | One application message as bytes. | `void`; puts the payload in the outgoing queue and returns without writing it on the caller thread. | Throws `IllegalStateException` if not running. |
| `stop()` | None | `void`; closes the socket and interrupts the other connection threads. | Safe to call repeatedly. |
| `isOpen()` | None | `boolean`; true when the internal running flag is true and the socket is not closed. | Does not prove the remote application is healthy. |
| `remoteAddress()` | None | `SocketAddress`; the socket's remote address. | May be null if the socket has no remote endpoint. |

#### Internal reader loop

1. While the connection is running, call `FrameCodec.readFrame(input)`.
2. Once a complete payload is available, call `listener.onMessage(this, payload)`.
3. On clean EOF, notify disconnect with a null cause.
4. On another `IOException`, notify disconnect with that exception.
5. Close the connection in the `finally` block.

#### Internal writer loop

1. While running, poll the `BlockingQueue<byte[]>` for up to 200 ms.
2. If a payload is available, call `FrameCodec.writeFrame(output, payload)`.
3. On write failure, notify disconnect with the exception.
4. Close the connection when the loop exits.

The independent threads separate socket reading from socket writing. However, the listener callback itself executes on the reader thread; application code must dispatch long-running work elsewhere.

### 3.5 `TcpServer`

Constructors:

```java
public TcpServer(int port, MessageListener listener)
public TcpServer(int port, InetAddress bindAddress, MessageListener listener)
```

- **Input:** TCP port (`1`–`65535`, or `0` for an OS-selected port), an optional bind address, and the listener shared by accepted connections. The two-argument constructor binds to the wildcard address.
- **Output:** an unstarted server object.

Methods:

| Method | Input | Return/output | Errors / notes |
|---|---|---|---|
| `start()` | None | `void`; creates/binds a `ServerSocket` and starts a daemon accept thread. | Throws `IOException` if binding fails. Repeated call while running does nothing. |
| `stop()` | None | `void`; stops accepting, closes the server socket, stops tracked connections, and clears the list. | Throws `IOException` if closing the server socket fails. Repeated call while stopped does nothing. |
| `localPort()` | None | `int`; actual local port selected/bound by the server. | Useful after starting a server constructed with port `0`. |
| `connections()` | None | `List<Connection>`; immutable snapshot of the currently tracked connection objects. | Disconnected connections are not currently removed from this list automatically; do not assume every returned item is open. |

The accept loop creates a new `Connection` for each accepted socket and starts it. `CopyOnWriteArrayList` supports safe iteration while connections are added. `SO_REUSEADDR` is enabled before binding to make local restart/rebind behavior more practical.

### 3.6 `TcpClient`

Constructors:

```java
public TcpClient(String host, int port, MessageListener listener)
public TcpClient(String host, int port, MessageListener listener, int connectTimeoutMs)
```

- **Input:** server hostname/IP, server port, callback listener, and optionally a connection timeout in milliseconds.
- **Default timeout:** 5,000 ms.
- **Output:** an unconnected client object. The TCP connection is opened by `start()`.

Methods:

| Method | Input | Return/output | Errors / notes |
|---|---|---|---|
| `start()` | None | `void`; connects the socket and starts its `Connection`. | Throws `IOException` with a message identifying host and port when connect fails. |
| `send(byte[] payload)` | One message as bytes. | `void`; forwards to the underlying `Connection` queue. | Throws `IllegalStateException` if `start()` has not successfully initialized the connection. |
| `stop()` | None | `void`; closes the underlying connection if one exists. | Safe when no connection exists. |
| `isConnected()` | None | `boolean`; true if a connection exists and reports open. | Does not guarantee the remote application is responsive. |

The current `TcpClient` is not an automatic reconnecting client. A stopped client instance should not be treated as a reconnectable session; create a new instance for a new connection attempt unless lifecycle behavior is deliberately extended.

## 4. End-to-end message example

Assume an application sends the UTF-8 text `PING`:

1. The application encodes the text into bytes: `"PING".getBytes(StandardCharsets.UTF_8)`.
2. It calls `client.send(payload)`.
3. `Connection.send()` enqueues the bytes and returns.
4. The writer thread writes a four-byte length (`4`) and then the four payload bytes.
5. The server's reader calls `FrameCodec.readFrame()` and receives exactly those four bytes.
6. The server listener decodes the bytes and decides what `PING` means.
7. If it replies, it calls `connection.send(replyBytes)`; the server writer thread transmits the response.
8. The client listener receives the response asynchronously in `onMessage()`.

## 5. Threading model and application rules

- Each server has one accept thread.
- Each accepted socket has its own `Connection`, with one reader thread and one writer thread.
- A client-side `Connection` uses the same two-thread model.
- Every connection has its own outgoing queue; payloads are not intentionally shared between clients by this transport.
- Listener callbacks can run concurrently for different connections. Implement shared Coordinator state with suitable synchronization or thread-safe data structures.
- Do not block `onMessage()` with long tasks. Enqueue the work in an application executor/task scheduler, then return. This allows the reader to continue receiving control messages on that connection.
- `send()` is queueing, not a synchronous write confirmation. The API currently exposes no future/callback for delivery or remote processing status.

## 6. Error and disconnect behavior

| Situation | Current behavior |
|---|---|
| Peer closes normally | Reader receives EOF; `onDisconnect(connection, null)` is called. |
| Peer closes during a frame | A read exception/EOF is detected; disconnect callback receives the exception when applicable. |
| Invalid frame length | `FrameCodec` throws `IOException`; the connection read loop reports the error and closes. |
| Socket write fails | Writer loop reports the `IOException` and closes. |
| Client cannot connect | `TcpClient.start()` throws `IOException` with host and port context. |
| Server port cannot bind | `TcpServer.start()` throws `IOException`. |
| Application calls stop | Socket is closed and connection threads are interrupted; normal peer-side disconnect detection follows. |

The Coordinator listens for `onDisconnect()`, removes the Worker from its active registry, and requeues any unfinished assignment.

## 7. Tests and acceptance coverage

The tests are plain Java classes run by `networking.tests.TestRunner`; test doubles represent the other project modules.

| Test | Requirement | What it verifies |
|---|---|---|
| `FrameCodecTest` | NET-03 | Frame round-trip, partial reads, and rejection of invalid frame length. |
| `TcpServerLoopbackTest` | NET-01 | A raw Java socket can connect, exchange a framed message, and release the port after shutdown. |
| `TcpClientTest` | NET-02 | Client/server message exchange and predictable failure when connecting to a closed port. |
| `MultipleClientsTest` | NET-04 | Concurrent clients receive their own echoed payload without cross-talk. |
| `AsyncCommunicationTest` | NET-05 | A control response can arrive before a simulated slow task completes, provided the listener dispatches the slow task to another thread. |
| `ConnectionLifecycleTest` | NET-06 | Disconnects are observed and sockets/ports are released after shutdown. |

Run:

```bash
mkdir -p out
javac --release 17 -d out src/networking/*.java src/networking/tests/*.java
java -cp out networking.tests.TestRunner
```

## 8. Current transport behavior

- Connections use plain TCP on the course LAN.
- The outgoing queue is unbounded. `send()` returns once the payload is queued locally.
- `TcpServer.connections()` retains closed connection entries until the server stops. The Coordinator maintains its own active Worker registry.
- Read and write failures can occur together. The Coordinator removes each Worker from its registry before recovering the range, so a second disconnect callback cannot requeue it again.
- Heartbeats and task recovery run in the application layer. A disconnected Worker must be launched again to rejoin a job.

Run the application-level checks to test the real Coordinator and Worker with the transport. [Integration checks](INTEGRATION.md#registration-retry-and-stop)
