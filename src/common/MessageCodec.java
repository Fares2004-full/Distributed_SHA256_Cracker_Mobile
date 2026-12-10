package common;

import com.cracker.engine.HashUtils;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

public class MessageCodec {
    private static final int PROTOCOL_VERSION = 1;
    private static final int HEADER_SIZE = 2 * Byte.BYTES;
    private static final int REGISTER_PAYLOAD_SIZE = HEADER_SIZE + Integer.BYTES;
    private static final int REGISTERED_PAYLOAD_SIZE = HEADER_SIZE + Long.BYTES;
    private static final int ASSIGN_FIXED_SIZE = HEADER_SIZE + 3 * Long.BYTES
            + HashUtils.SHA256_BYTES + 2 * Integer.BYTES;
    private static final int RESULT_FIXED_SIZE = HEADER_SIZE + 4 * Long.BYTES + Byte.BYTES;
    private static final int MATCH_FIXED_SIZE = Long.BYTES + Integer.BYTES;

    public byte[] encodeRegister(int threads) {
        validateThreadCount(threads);

        ByteBuffer buffer = writeHeader(MessageType.REGISTER, REGISTER_PAYLOAD_SIZE);
        buffer.putInt(threads);
        return buffer.array();
    }

    public int decodeRegister(byte[] payload) {
        ByteBuffer buffer = readHeader(payload, MessageType.REGISTER, REGISTER_PAYLOAD_SIZE);
        int threads = buffer.getInt();
        validateThreadCount(threads);
        return threads;
    }

    public byte[] encodeRegistered(long workerId) {
        validateWorkerId(workerId);

        ByteBuffer buffer = writeHeader(MessageType.REGISTERED, REGISTERED_PAYLOAD_SIZE);
        buffer.putLong(workerId);
        return buffer.array();
    }

    public long decodeRegistered(byte[] payload) {
        ByteBuffer buffer = readHeader(payload, MessageType.REGISTERED, REGISTERED_PAYLOAD_SIZE);
        long workerId = buffer.getLong();
        validateWorkerId(workerId);
        return workerId;
    }

    public byte[] encodeAssign(Assignment assignment) {
        byte[] digest = HashUtils.hexToBytes(assignment.targetHash());
        byte[] alphabet = encodeText(assignment.alphabet());

        ByteBuffer buffer = writeHeader(MessageType.ASSIGN, ASSIGN_FIXED_SIZE + alphabet.length);
        buffer.putLong(assignment.attemptId());
        buffer.putLong(assignment.startInclusive());
        buffer.putLong(assignment.endExclusive());
        buffer.put(digest);
        buffer.putInt(alphabet.length);
        buffer.put(alphabet);
        buffer.putInt(assignment.length());
        return buffer.array();
    }

    public Assignment decodeAssign(byte[] payload) {
        if (payload == null || payload.length < ASSIGN_FIXED_SIZE) {
            throw new IllegalArgumentException("ASSIGN payload is too short");
        }
        ByteBuffer buffer = readHeader(ByteBuffer.wrap(payload), MessageType.ASSIGN);
        long attemptId = buffer.getLong();
        long startInclusive = buffer.getLong();
        long endExclusive = buffer.getLong();
        byte[] digest = new byte[HashUtils.SHA256_BYTES];
        buffer.get(digest);

        String alphabet = readText(buffer, Integer.BYTES);
        return new Assignment(attemptId, startInclusive, endExclusive, HashUtils.bytesToHex(digest),
                alphabet, buffer.getInt());
    }

    public byte[] encodeResult(AssignmentResult result) {
        byte[] match = result.match() == null ? null : encodeText(result.match());
        int size = RESULT_FIXED_SIZE;
        if (match != null) {
            size += MATCH_FIXED_SIZE + match.length;
        }

        ByteBuffer buffer = writeHeader(MessageType.RESULT, size);
        buffer.putLong(result.chunkId());
        buffer.putLong(result.attemptId());
        buffer.put((byte) result.status().code());
        buffer.putLong(result.hashesComputed());
        buffer.putLong(result.elapsedNanos());
        if (match != null) {
            buffer.putLong(result.matchIndex());
            buffer.putInt(match.length);
            buffer.put(match);
        }
        return buffer.array();
    }

    public AssignmentResult decodeResult(byte[] payload) {
        if (payload == null || payload.length < RESULT_FIXED_SIZE) {
            throw new IllegalArgumentException("RESULT payload is too short");
        }
        ByteBuffer buffer = readHeader(ByteBuffer.wrap(payload), MessageType.RESULT);
        long chunkId = buffer.getLong();
        long attemptId = buffer.getLong();
        ComputationStatus status = ComputationStatus.fromCode(Byte.toUnsignedInt(buffer.get()));
        long hashesComputed = buffer.getLong();
        long elapsedNanos = buffer.getLong();
        if (status == ComputationStatus.FOUND) {
            if (buffer.remaining() < MATCH_FIXED_SIZE) {
                throw new IllegalArgumentException("RESULT is missing match details");
            }
            long matchIndex = buffer.getLong();
            String match = readText(buffer, 0);
            return new AssignmentResult(chunkId, attemptId, status, hashesComputed, elapsedNanos, matchIndex, match);
        }
        if (buffer.hasRemaining()) {
            throw new IllegalArgumentException("Unexpected trailing bytes in RESULT");
        }
        return new AssignmentResult(chunkId, attemptId, status, hashesComputed, elapsedNanos);
    }

    public byte[] encodeShutdown() {
        return writeHeader(MessageType.SHUTDOWN, HEADER_SIZE).array();
    }

    public byte[] encodeAbort() {
        return writeHeader(MessageType.ABORT, HEADER_SIZE).array();
    }

    public byte[] encodeHeartbeat() {
        return writeHeader(MessageType.HEARTBEAT, HEADER_SIZE).array();
    }

    public void decodeHeartbeat(byte[] payload) {
        readHeader(payload, MessageType.HEARTBEAT, HEADER_SIZE);
    }

    public MessageType messageType(byte[] payload) {
        if (payload == null || payload.length < HEADER_SIZE) {
            throw new IllegalArgumentException("Message is missing its header");
        }
        return readMessageType(ByteBuffer.wrap(payload));
    }

    public void decodeShutdown(byte[] payload) {
        readHeader(payload, MessageType.SHUTDOWN, HEADER_SIZE);
    }

    public MessageType decodeStopSignal(byte[] payload) {
        if (payload == null || payload.length != HEADER_SIZE) {
            throw new IllegalArgumentException("Stop signal must be " + HEADER_SIZE + " bytes");
        }
        MessageType type = readMessageType(ByteBuffer.wrap(payload));
        if (type != MessageType.SHUTDOWN && type != MessageType.ABORT) {
            throw new IllegalArgumentException("Expected ABORT or SHUTDOWN, got " + type);
        }
        return type;
    }

    private static byte[] encodeText(String text) {
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(text)) {
            throw new IllegalArgumentException("Message text must be valid UTF-8");
        }
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String readText(ByteBuffer buffer, int bytesAfterText) {
        int length = buffer.getInt();
        if (length <= 0 || length != buffer.remaining() - bytesAfterText) {
            throw new IllegalArgumentException("Invalid message text length");
        }
        byte[] bytes = new byte[length];
        buffer.get(bytes);
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException failure) {
            throw new IllegalArgumentException("Message text must be valid UTF-8", failure);
        }
    }

    private static ByteBuffer writeHeader(MessageType type, int payloadSize) {
        ByteBuffer buffer = ByteBuffer.allocate(payloadSize);
        buffer.put((byte) PROTOCOL_VERSION);
        buffer.put((byte) type.code());
        return buffer;
    }

    private static ByteBuffer readHeader(byte[] payload, MessageType expectedType, int payloadSize) {
        if (payload == null || payload.length != payloadSize) {
            throw new IllegalArgumentException(expectedType + " payload must be " + payloadSize + " bytes");
        }
        return readHeader(ByteBuffer.wrap(payload), expectedType);
    }

    private static ByteBuffer readHeader(ByteBuffer buffer, MessageType expectedType) {
        MessageType type = readMessageType(buffer);
        if (type != expectedType) {
            throw new IllegalArgumentException("Expected " + expectedType + ", got " + type);
        }
        return buffer;
    }

    private static MessageType readMessageType(ByteBuffer buffer) {
        int version = Byte.toUnsignedInt(buffer.get());
        if (version != PROTOCOL_VERSION) {
            throw new IllegalArgumentException("Unsupported protocol version: " + version);
        }

        return MessageType.fromCode(Byte.toUnsignedInt(buffer.get()));
    }

    private static void validateThreadCount(int threads) {
        if (threads <= 0) {
            throw new IllegalArgumentException("Thread count must be positive: " + threads);
        }
    }

    private static void validateWorkerId(long workerId) {
        if (workerId <= 0) {
            throw new IllegalArgumentException("Worker ID must be positive: " + workerId);
        }
    }
}
