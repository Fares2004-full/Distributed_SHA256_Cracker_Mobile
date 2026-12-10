package networking.tests;

import networking.FrameCodec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Covers NET-03's acceptance criteria directly: a round trip through the wire format,
 * a stream that only ever hands back a few bytes at a time (simulating TCP splitting one
 * message across several reads), and a corrupted length prefix.
 */
public final class FrameCodecTest {

    public static void run() throws Exception {
        roundTrip();
        partialReads();
        invalidLength();
    }

    private static void roundTrip() throws IOException {
        byte[] original = "HELLO SERVER".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        FrameCodec.writeFrame(out, original);
        byte[] decoded = FrameCodec.readFrame(new ByteArrayInputStream(out.toByteArray()));

        TestRunner.assertTrue("roundTrip: payload matches", Arrays.equals(original, decoded));
    }

    /**
     * A chopped-up InputStream: every read() call returns at most `chunkSize` bytes, even
     * if more are available. This is exactly the behavior the issue warns about -- a
     * sender's two messages, or even one message, can arrive to the reader split across
     * several TCP reads. DataInputStream.readFully() (used inside FrameCodec.readFrame)
     * is what makes this transparent: it loops until it has every byte it asked for.
     */
    private static void partialReads() throws IOException {
        byte[] original = "a slightly longer payload to make sure chunking actually happens"
                .getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        FrameCodec.writeFrame(encoded, original);

        InputStream chunked = new ChunkedInputStream(encoded.toByteArray(), 3);
        byte[] decoded = FrameCodec.readFrame(chunked);

        TestRunner.assertTrue("partialReads: payload matches despite 3-byte chunks",
                Arrays.equals(original, decoded));
    }

    private static void invalidLength() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // A length prefix of -1 (0xFFFFFFFF), with no payload behind it.
        out.write(0xFF);
        out.write(0xFF);
        out.write(0xFF);
        out.write(0xFF);

        boolean threw = false;
        try {
            FrameCodec.readFrame(new ByteArrayInputStream(out.toByteArray()));
        } catch (IOException expected) {
            threw = true;
        }
        TestRunner.assertTrue("invalidLength: negative length is rejected", threw);
    }

    /** Hands back at most `chunkSize` bytes per read(), to force partial reads. */
    private static final class ChunkedInputStream extends InputStream {
        private final byte[] data;
        private final int chunkSize;
        private int pos;

        ChunkedInputStream(byte[] data, int chunkSize) {
            this.data = data;
            this.chunkSize = chunkSize;
        }

        @Override
        public int read() {
            if (pos >= data.length) {
                return -1;
            }
            return data[pos++] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (pos >= data.length) {
                return -1;
            }
            int toCopy = Math.min(chunkSize, Math.min(len, data.length - pos));
            System.arraycopy(data, pos, b, off, toCopy);
            pos += toCopy;
            return toCopy;
        }
    }
}
