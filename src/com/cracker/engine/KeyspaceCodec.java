package com.cracker.engine;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class KeyspaceCodec {

    public static final String DEFAULT_CHARSET = "abcdefghijklmnopqrstuvwxyz0123456789";

    private final byte[] alphabetBytes;
    private final int N;
    private final int passwordLength;
    private final long keyspaceSize;

    public KeyspaceCodec(int passwordLength) {
        this(DEFAULT_CHARSET, passwordLength);
    }

    public KeyspaceCodec(String charset, int passwordLength) {
        if (charset == null) {
            throw new NullPointerException("charset must not be null");
        }
        if (charset.isEmpty()) {
            throw new IllegalArgumentException("charset must not be empty");
        }
        if (passwordLength <= 0) {
            throw new IllegalArgumentException("passwordLength must be positive");
        }

        byte[] bytes = new byte[charset.length()];
        boolean[] seen = new boolean[128]; // 32 slots [0,31] kept to match index directly with ASCII value

        for (int i = 0; i < charset.length(); i++) {
            char c = charset.charAt(i);
            if (c < 32 || c > 126) {
                throw new IllegalArgumentException("invalid char at index => " + i);
            }
            if (seen[c]) {
                throw new IllegalArgumentException("char must be unique, invalid => '" + c + "'");
            }
            seen[c] = true;
            bytes[i] = (byte) c;
        }

        this.alphabetBytes = bytes;
        this.N = this.alphabetBytes.length;
        this.passwordLength = passwordLength;
        this.keyspaceSize = computeKeyspaceSize(this.N, this.passwordLength);
    }

    public int getN() {
        return N;
    }

    public int getPasswordLength() {
        return passwordLength;
    }

    public long getKeyspaceSize() {
        return keyspaceSize;
    }

    public static long computeKeyspaceSize(int charsetLength, int passwordLength) {
        if (charsetLength <= 0) {
            throw new IllegalArgumentException("charsetLength must be positive");
        }
        if (passwordLength <= 0) {
            throw new IllegalArgumentException("passwordLength must be positive");
        }

        if (charsetLength == 1) {
            return 1;
        }
        long size = 1;
        for (int position = 0; position < passwordLength; position++) {
            if (size > Long.MAX_VALUE / charsetLength) {
                throw new ArithmeticException(
                        "Keyspace size (" + charsetLength + "^" + passwordLength + ") exceeds Long.MAX_VALUE");
            }
            size *= charsetLength;
        }
        return size;
    }

    // use in debug and unit test only
    public void indexToBytes(long index, byte[] candidateBuffer) {
        if (candidateBuffer == null) {
            throw new NullPointerException("candidateBuffer must not be null");
        }
        if (candidateBuffer.length != passwordLength) {
            throw new IllegalArgumentException("candidateBuffer length must be " + passwordLength);
        }
        if (index < 0 || index > keyspaceSize - 1) {
            throw new IndexOutOfBoundsException("invalid index");
        }

        long current = index;
        for (int pos = passwordLength - 1; pos >= 0; pos--) {
            int charIndex = (int) (current % N);
            candidateBuffer[pos] = alphabetBytes[charIndex];
            current /= N; // as shift N
        }
    }

    public byte[] indexToBytes(long index) {
        byte[] out = new byte[passwordLength];
        indexToBytes(index, out);
        return out;
    }

    public String indexToString(long index) {
        return new String(indexToBytes(index), StandardCharsets.US_ASCII);
    }

 
    public void initState(long index, int[] digits, byte[] candidateBuffer) {
        Objects.requireNonNull(digits, "digits must not be null");
        Objects.requireNonNull(candidateBuffer, "candidateBuffer must not be null");
        
        if (index < 0 || index >= keyspaceSize) {
            throw new IndexOutOfBoundsException(
                "Index " + index + " is out of bounds for keyspace [0, " + keyspaceSize + ")"
            );
        }
        
        if (digits.length != passwordLength || candidateBuffer.length != passwordLength) {
            throw new IllegalArgumentException(
                "digits and candidateBuffer lengths must be " + passwordLength
            );
        }

        long current = index;
        for (int pos = passwordLength - 1; pos >= 0; pos--) {
            int digit = (int) (current % N);
            digits[pos] = digit;
            candidateBuffer[pos] = alphabetBytes[digit];
            current /= N;
        }
    }

 
    public void increment(int[] digits, byte[] candidateBuffer) {
        int last = passwordLength - 1;
        int next = digits[last] + 1;
        if (next < N) {
            digits[last] = next;
            candidateBuffer[last] = alphabetBytes[next];
            return;
        }

        digits[last] = 0;
        candidateBuffer[last] = alphabetBytes[0];
        for (int pos = last - 1; pos >= 0; pos--) {
            int d = digits[pos] + 1;
            if (d < N) {
                digits[pos] = d;
                candidateBuffer[pos] = alphabetBytes[d];
                return;
            }
            digits[pos] = 0;
            candidateBuffer[pos] = alphabetBytes[0];
        }
    }
}
