package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Key arena: stores all normalized keys (tokens and phrase keys) in a single byte[] with int[] offsets.
 * KeyId = index in offsets array (0 to n-1).
 * Memory: 1 byte per UTF-8 byte + 4 bytes per key for offset.
 */
public final class KeyArena {

    private final byte[] bytes;
    private final int[] offsets; // length = numKeys + 1, offsets[i] = start of key i, offsets[numKeys] = bytes.length

    KeyArena(byte[] bytes, int[] offsets) {
        this.bytes = bytes;
        this.offsets = offsets;
    }

    /**
     * Number of keys in the arena.
     */
    public int size() {
        return offsets.length - 1;
    }

    /**
     * Returns the key bytes for the given keyId (no copy).
     */
    public byte[] getKeyBytes(int keyId) {
        int start = offsets[keyId];
        int end = offsets[keyId + 1];
        return Arrays.copyOfRange(bytes, start, end);
    }

    /**
     * Returns the key as a String (for debugging).
     */
    public String getKey(int keyId) {
        int start = offsets[keyId];
        int end = offsets[keyId + 1];
        return new String(bytes, start, end - start, StandardCharsets.UTF_8);
    }

    /**
     * True when the key with the given keyId is exactly the given UTF-8 bytes. No String allocation.
     */
    public boolean keyEquals(int keyId, byte[] utf8) {
        int start = offsets[keyId];
        int end = offsets[keyId + 1];
        if (end - start != utf8.length) {
            return false;
        }
        for (int i = 0; i < utf8.length; i++) {
            if (bytes[start + i] != utf8[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns the raw bytes array (for serialization).
     */
    public byte[] bytes() {
        return bytes;
    }

    /**
     * Returns the offsets array (for serialization).
     */
    public int[] offsets() {
        return offsets;
    }

    /**
     * Serializes the arena to a DataOutput.
     */
    public void writeTo(DataOutput out) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
        out.writeInt(offsets.length);
        for (int offset : offsets) {
            out.writeInt(offset);
        }
    }

    /**
     * Deserializes the arena from a DataInput.
     */
    public static KeyArena readFrom(DataInput in) throws IOException {
        int bytesLen = in.readInt();
        byte[] bytes = new byte[bytesLen];
        in.readFully(bytes);
        int offsetsLen = in.readInt();
        int[] offsets = new int[offsetsLen];
        for (int i = 0; i < offsetsLen; i++) {
            offsets[i] = in.readInt();
        }
        return new KeyArena(bytes, offsets);
    }

    /**
     * Builder for constructing a KeyArena. Growable primitive arrays; keys are added in keyId order.
     */
    public static class Builder {
        private byte[] bytes = new byte[1024];
        private int byteLen;
        private int[] offsets = new int[16];
        private int offsetLen = 1; // first offset is 0

        public Builder() {
            offsets[0] = 0;
        }

        public int addKey(String key) {
            byte[] utf8 = key.getBytes(StandardCharsets.UTF_8);
            ensureBytes(byteLen + utf8.length);
            System.arraycopy(utf8, 0, bytes, byteLen, utf8.length);
            byteLen += utf8.length;
            if (offsetLen == offsets.length) {
                offsets = Arrays.copyOf(offsets, offsets.length * 2);
            }
            offsets[offsetLen++] = byteLen;
            return offsetLen - 2; // keyId = offsetLen - 2
        }

        public KeyArena build() {
            byte[] byteArray = Arrays.copyOf(bytes, byteLen);
            int[] offsetArray = Arrays.copyOf(offsets, offsetLen);
            return new KeyArena(byteArray, offsetArray);
        }

        private void ensureBytes(int needed) {
            if (needed > bytes.length) {
                int cap = bytes.length;
                while (cap < needed) {
                    cap *= 2;
                }
                bytes = Arrays.copyOf(bytes, cap);
            }
        }
    }
}
