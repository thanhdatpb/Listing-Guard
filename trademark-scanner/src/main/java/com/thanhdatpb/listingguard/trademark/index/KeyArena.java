package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Key arena: stores all normalized keys (tokens) in a single byte[] with int[] offsets.
 * KeyId = index in offsets array (0 to n-1).
 * Memory: 1 byte per char + 4 bytes per key for offset.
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
     * Builder for constructing a KeyArena.
     */
    public static class Builder {
        private final java.util.ArrayList<Byte> bytes = new java.util.ArrayList<>();
        private final java.util.ArrayList<Integer> offsets = new java.util.ArrayList<>();

        public Builder() {
            offsets.add(0); // first offset is 0
        }

        public int addKey(String key) {
            int start = bytes.size();
            for (int i = 0; i < key.length(); ) {
                int cp = key.codePointAt(i);
                i += Character.charCount(cp);
                if (cp <= 0x7F) {
                    bytes.add((byte) cp);
                } else {
                    // Non-ASCII: encode as UTF-8
                    byte[] utf8 = new String(Character.toChars(cp)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    for (byte b : utf8) {
                        bytes.add(b);
                    }
                }
            }
            int end = bytes.size();
            offsets.add(end);
            return offsets.size() - 2; // keyId = offsets.size() - 2
        }

        public KeyArena build() {
            byte[] byteArray = new byte[bytes.size()];
            for (int i = 0; i < bytes.size(); i++) {
                byteArray[i] = bytes.get(i);
            }
            int[] offsetArray = new int[offsets.size()];
            for (int i = 0; i < offsets.size(); i++) {
                offsetArray[i] = offsets.get(i);
            }
            return new KeyArena(byteArray, offsetArray);
        }
    }
}
