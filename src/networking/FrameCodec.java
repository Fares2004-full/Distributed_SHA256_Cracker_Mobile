package networking;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;


public final class FrameCodec {

    public static final int MAX_FRAME_SIZE = 16 * 1024 * 1024; // 16 MB

    private FrameCodec() {
    }


    public static void writeFrame(OutputStream out, byte[] payload) throws IOException {
        if (payload.length > MAX_FRAME_SIZE) {
            throw new IOException("Frame too large: " + payload.length + " bytes");
        }
        DataOutputStream dos = new DataOutputStream(out);
        dos.writeInt(payload.length);
        dos.write(payload);
        dos.flush();
    }


    public static byte[] readFrame(InputStream in) throws IOException {
        DataInputStream dis = new DataInputStream(in);
        int length = dis.readInt(); // throws EOFException if the peer closed mid-header
        if (length < 0 || length > MAX_FRAME_SIZE) {
            throw new IOException("Invalid frame length: " + length);
        }
        byte[] payload = new byte[length];
        dis.readFully(payload); // loops internally until all length bytes arrive, or throws EOFException
        return payload;
    }
}
