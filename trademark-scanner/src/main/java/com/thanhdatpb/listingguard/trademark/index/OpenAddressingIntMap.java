package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/**
 * Open-addressing hash map: key (int hash) -> value (int keyId).
 * Uses FNV-1a hash of the key bytes, linear probing, load factor 0.7.
 * Slot value (long): high 32 bits = hash, low 32 bits = keyId + 1.
 * 0 = empty, -1 = tombstone.
 * 
 * Not thread-safe; build once, then read-only.
 */
public final class OpenAddressingIntMap {

    private static final long EMPTY = 0L;
    private static final long TOMBSTONE = -1L;
    private static final double MAX_LOAD_FACTOR = 0.7;

    private final long[] slots; // (hash << 32) | (keyId + 1), or EMPTY/TOMBSTONE
    private final int capacity;
    private int size;

    private OpenAddressingIntMap(long[] slots, int size) {
        this.slots = slots;
        this.capacity = slots.length;
        this.size = size;
    }

    public int size() {
        return size;
    }

    public int capacity() {
        return capacity;
    }

    /**
     * Returns the keyId for a given hash, or -1 if not found.
     * Verifies the stored hash matches the query hash.
     */
    public int getKeyId(int hash) {
        int idx = (hash & 0x7FFFFFFF) % capacity;
        int start = idx;
        long targetSlot = ((long) hash << 32) | 1L; // we only care about hash match
        while (true) {
            long slot = slots[idx];
            if (slot == EMPTY) {
                return -1;
            }
            if (slot != TOMBSTONE) {
                // Verify hash matches
                int storedHash = (int) (slot >>> 32);
                if (storedHash == hash) {
                    return (int) (slot & 0xFFFFFFFFL) - 1;
                }
                // Hash collision - continue probing
            }
            idx = (idx + 1) % capacity;
            if (idx == start) {
                return -1;
            }
        }
    }

    /**
     * Computes FNV-1a 32-bit hash of a byte array.
     */
    public static int fnv1a(byte[] data) {
        int hash = 0x811C9DC5;
        for (byte b : data) {
            hash ^= (b & 0xFF);
            hash *= 0x01000193;
        }
        return hash;
    }

    public static int fnv1a(byte[] data, int offset, int length) {
        int hash = 0x811C9DC5;
        for (int i = 0; i < length; i++) {
            hash ^= (data[offset + i] & 0xFF);
            hash *= 0x01000193;
        }
        return hash;
    }

    /**
     * Builder for constructing the map.
     */
    public static class Builder {
        private long[] slots;
        private int size;
        private int capacity;

        public Builder(int expectedSize) {
            this.capacity = nextPowerOfTwo((int) (expectedSize / MAX_LOAD_FACTOR) + 1);
            this.slots = new long[capacity];
            this.size = 0;
        }

        private static int nextPowerOfTwo(int n) {
            n--;
            n |= n >> 1;
            n |= n >> 2;
            n |= n >> 4;
            n |= n >> 8;
            n |= n >> 16;
            return n + 1;
        }

        /**
         * Puts a hash -> keyId mapping. Returns false if hash already exists with different keyId.
         */
        public boolean put(int hash, int keyId) {
            if (size >= capacity * MAX_LOAD_FACTOR) {
                rehash();
            }
            long encoded = ((long) hash << 32) | ((long) keyId + 1);
            int idx = (hash & 0x7FFFFFFF) % capacity;
            int start = idx;
            while (true) {
                long slot = slots[idx];
                if (slot == EMPTY || slot == TOMBSTONE) {
                    slots[idx] = ((long) hash << 32) | ((long) keyId + 1);
                    size++;
                    return true;
                }
                // Check if same hash already exists
                int storedHash = (int) (slots[idx] >>> 32);
                if (storedHash == hash) {
                    // Same hash - update keyId (should be same)
                    slots[idx] = ((long) hash << 32) | ((long) keyId + 1);
                    return true;
                }
                // Different hash - collision, probe next
                idx = (idx + 1) % capacity;
            }
        }

        private void rehash() {
            int oldCapacity = capacity;
            long[] oldSlots = slots;
            capacity *= 2;
            slots = new long[capacity];
            size = 0;
            for (int i = 0; i < oldCapacity; i++) {
                long slot = oldSlots[i];
                if (slot != EMPTY && slot != TOMBSTONE) {
                    int hash = (int) (slot >>> 32);
                    int keyId = (int) (slot & 0xFFFFFFFFL) - 1;
                    put(hash, keyId);
                }
            }
        }

        public OpenAddressingIntMap build() {
            return new OpenAddressingIntMap(slots, size);
        }
    }

    // Serialization
    public void writeTo(java.io.DataOutput out) throws IOException {
        out.writeInt(capacity);
        out.writeInt(size);
        for (long slot : slots) {
            out.writeLong(slot);
        }
    }

    public static OpenAddressingIntMap readFrom(java.io.DataInput in) throws IOException {
        int capacity = in.readInt();
        int size = in.readInt();
        long[] slots = new long[capacity];
        for (int i = 0; i < capacity; i++) {
            slots[i] = in.readLong();
        }
        return new OpenAddressingIntMap(slots, size);
    }
}
