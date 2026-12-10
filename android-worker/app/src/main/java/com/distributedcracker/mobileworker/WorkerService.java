
private static ByteBuffer body(byte[] payload, int type, int expectedLength)
        throws IOException {

    if (payload.length != expectedLength
            || payload[0] != 1
            || Byte.toUnsignedInt(payload[1]) != type) {
        throw new IOException("Invalid response from Coordinator");
    }

    ByteBuffer buffer = ByteBuffer.wrap(payload)
            .order(ByteOrder.BIG_ENDIAN);

    buffer.position(2);

    return buffer.slice().order(ByteOrder.BIG_ENDIAN);
}
