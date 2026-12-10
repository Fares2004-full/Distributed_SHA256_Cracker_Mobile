package common;

import networking.FrameCodec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HexFormat;

public class MessageCodecTest {
    public static void main(String[] args) throws IOException {
        MessageCodec codec = new MessageCodec();
        checkRegister(codec);
        checkRegistered(codec);
        checkAssign(codec);
        checkResult(codec);
        checkStopSignals(codec);
        checkHeartbeat(codec);
        System.out.println("All message codec checks passed.");
    }

    private static void checkRegister(MessageCodec codec) throws IOException {
        byte[] expected = {1, 1, 0, 0, 0, 4};
        byte[] encoded = codec.encodeRegister(4);
        if (!Arrays.equals(encoded, expected) || codec.decodeRegister(expected) != 4) {
            throw new AssertionError("REGISTER does not match the documented wire format");
        }

        if (codec.decodeRegister(roundTripFrame(encoded)) != 4) {
            throw new AssertionError("Framing changed the registration thread count");
        }

        rejects("unsupported version", () -> codec.decodeRegister(new byte[]{2, 1, 0, 0, 0, 4}));
        rejects("wrong message type", () -> codec.decodeRegister(new byte[]{1, 2, 0, 0, 0, 4}));
        rejects("unknown message type", () -> codec.decodeRegister(new byte[]{1, 0, 0, 0, 0, 4}));
        rejects("null payload", () -> codec.decodeRegister(null));
        rejects("truncated thread count", () -> codec.decodeRegister(Arrays.copyOf(expected, 5)));
        rejects("trailing byte", () -> codec.decodeRegister(Arrays.copyOf(expected, 7)));
        rejects("zero threads", () -> codec.decodeRegister(new byte[]{1, 1, 0, 0, 0, 0}));
        rejects("negative threads", () -> codec.encodeRegister(-1));
    }

    private static void checkRegistered(MessageCodec codec) throws IOException {
        long workerId = 4_294_967_298L;
        byte[] expected = {1, 2, 0, 0, 0, 1, 0, 0, 0, 2};
        byte[] encoded = codec.encodeRegistered(workerId);
        if (!Arrays.equals(encoded, expected) || codec.decodeRegistered(expected) != workerId) {
            throw new AssertionError("REGISTERED does not match the documented wire format");
        }
        if (codec.decodeRegistered(roundTripFrame(encoded)) != workerId) {
            throw new AssertionError("Framing changed the registered worker ID");
        }

        rejects("wrong type for REGISTERED", () -> codec.decodeRegistered(new byte[]{1, 1, 0, 0, 0, 1, 0, 0, 0, 2}));
        rejects("truncated worker ID", () -> codec.decodeRegistered(Arrays.copyOf(expected, 9)));
        rejects("trailing byte after worker ID", () -> codec.decodeRegistered(Arrays.copyOf(expected, 11)));
        rejects("zero worker ID", () -> codec.decodeRegistered(new byte[]{1, 2, 0, 0, 0, 0, 0, 0, 0, 0}));
        rejects("negative worker ID", () -> codec.encodeRegistered(-1));
    }

    private static void checkAssign(MessageCodec codec) throws IOException {
        String targetHash = "ab".repeat(32);
        Assignment assignment = new Assignment(7, 2_147_483_648L, 2_147_483_658L, targetHash, "abc", 20);
        byte[] expected = HexFormat.of().parseHex(
                "0104" + "0000000000000007" + "0000000080000000" + "000000008000000a"
                        + targetHash + "00000003" + "616263" + "00000014");
        byte[] encoded = codec.encodeAssign(assignment);
        if (!Arrays.equals(encoded, expected) || !codec.decodeAssign(expected).equals(assignment)) {
            throw new AssertionError("ASSIGN does not match the documented wire format");
        }
        if (!codec.decodeAssign(roundTripFrame(encoded)).equals(assignment)) {
            throw new AssertionError("Framing changed the assignment");
        }

        rejects("truncated ASSIGN", () -> codec.decodeAssign(Arrays.copyOf(expected, expected.length - 1)));
        rejects("trailing byte after ASSIGN", () -> codec.decodeAssign(Arrays.copyOf(expected, expected.length + 1)));
        int alphabetLengthOffset = 2 + 3 * Long.BYTES + 32;
        byte[] badLength = expected.clone();
        ByteBuffer.wrap(badLength).putInt(alphabetLengthOffset, Integer.MAX_VALUE);
        rejects("oversized alphabet length", () -> codec.decodeAssign(badLength));
        byte[] badAlphabet = expected.clone();
        badAlphabet[alphabetLengthOffset + Integer.BYTES] = (byte) 0xFF;
        rejects("invalid UTF-8 alphabet", () -> codec.decodeAssign(badAlphabet));
        byte[] zeroAttempt = expected.clone();
        ByteBuffer.wrap(zeroAttempt).putLong(2, 0);
        rejects("zero attempt ID", () -> codec.decodeAssign(zeroAttempt));
        rejects("empty assignment range", () -> new Assignment(7, 20, 20, targetHash, "abc", 3));
    }

    private static void checkResult(MessageCodec codec) throws IOException {
        String headerAndIds = "0105" + "0000000000000014" + "0000000000000007";
        String counters = "000000000000000a" + "0000000000000200";
        String match = "0000000000000018" + "00000004" + "61626361";

        checkResultBytes(codec, new AssignmentResult(20, 7, ComputationStatus.FOUND, 10, 512, 24, "abca"),
                headerAndIds + "01" + counters + match);
        checkResultBytes(codec, new AssignmentResult(20, 7, ComputationStatus.NOT_FOUND, 10, 512),
                headerAndIds + "02" + counters);
        checkResultBytes(codec, new AssignmentResult(20, 7, ComputationStatus.CANCELED, 10, 512),
                headerAndIds + "03" + counters);
        checkResultBytes(codec, new AssignmentResult(20, 7, ComputationStatus.FAILED, 10, 512),
                headerAndIds + "04" + counters);

        HexFormat hex = HexFormat.of();
        rejects("FOUND with no match", () -> codec.decodeResult(hex.parseHex(headerAndIds + "01" + counters)));
        rejects("truncated match", () -> codec.decodeResult(hex.parseHex(headerAndIds + "01" + counters + "00")));
        rejects("trailing bytes on NOT_FOUND", () -> codec.decodeResult(hex.parseHex(headerAndIds + "02" + counters + "00")));
        rejects("unknown result status", () -> codec.decodeResult(hex.parseHex(headerAndIds + "FF" + counters)));
        rejects("negative hash count", () -> new AssignmentResult(20, 7, ComputationStatus.FAILED, -1, 0));
    }

    private static void checkResultBytes(MessageCodec codec, AssignmentResult result, String expectedHex)
            throws IOException {
        byte[] expected = HexFormat.of().parseHex(expectedHex);
        byte[] encoded = codec.encodeResult(result);
        if (!Arrays.equals(encoded, expected) || !codec.decodeResult(roundTripFrame(encoded)).equals(result)) {
            throw new AssertionError("RESULT does not match the documented wire format for " + result.status());
        }
    }

    private static byte[] roundTripFrame(byte[] payload) throws IOException {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        FrameCodec.writeFrame(stream, payload);
        return FrameCodec.readFrame(new ByteArrayInputStream(stream.toByteArray()));
    }

    private static void checkStopSignals(MessageCodec codec) throws IOException {
        byte[] shutdown = codec.encodeShutdown();
        if (!Arrays.equals(shutdown, new byte[]{1, 7})) {
            throw new AssertionError("Unexpected SHUTDOWN header");
        }
        codec.decodeShutdown(roundTripFrame(shutdown));
        rejects("trailing byte in SHUTDOWN", () -> codec.decodeShutdown(new byte[]{1, 7, 0}));
        byte[] abort = codec.encodeAbort();
        if (!Arrays.equals(abort, new byte[]{1, 6}) || codec.decodeStopSignal(roundTripFrame(abort)) != MessageType.ABORT) {
            throw new AssertionError("Unexpected ABORT message");
        }
        rejects("trailing byte in ABORT", () -> codec.decodeStopSignal(new byte[]{1, 6, 0}));
    }

    private static void checkHeartbeat(MessageCodec codec) throws IOException {
        byte[] heartbeat = codec.encodeHeartbeat();
        if (!Arrays.equals(heartbeat, new byte[]{1, 3}) || codec.messageType(heartbeat) != MessageType.HEARTBEAT) {
            throw new AssertionError("Unexpected HEARTBEAT message");
        }
        codec.decodeHeartbeat(roundTripFrame(heartbeat));
        rejects("trailing byte in HEARTBEAT", () -> codec.decodeHeartbeat(new byte[]{1, 3, 0}));
    }

    private static void rejects(String description, Runnable operation) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected rejection of " + description);
    }
}
