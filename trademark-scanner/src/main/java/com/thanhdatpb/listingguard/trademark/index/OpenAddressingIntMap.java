package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/**
 * Open-addressing hash map: key (int hash) -> value (int keyId).
 * Uses linear probing, load factor 0.7. Slot value (long): high 32 bits = hash, low 32 bits = keyId + 1.
 * 0 = empty, -1 = tombstone.
 *
 * <p>Two different keys can share one 32-bit hash (a real event over a million tokens). Such entries are
 * <em>both</em> kept as separate slots: {@link #getKeyId(int)} returns only the first one, so callers that
 * must be exact (the index's exact lookup) use {@link #getAllKeyIds(int)} and verify the key bytes
 * themselves. No entry is ever removed, so the probe chain from the home slot up to the first empty slot
 * always contains every entry of a hash.
 *
 * <p>Not thread-safe; build once, then read-only.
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
     * Returns the first keyId for a given hash, or -1 if not found. Callers that cannot tolerate
     * 32-bit hash collisions must use {@link #getAllKeyIds(int)} instead.
     */
    public int getKeyId(int hash) {
        int idx = (hash & 0x7FFFFFFF) % capacity;
        int start = idx;
        while (true) {
            long slot = slots[idx];
            if (slot == EMPTY) {
                return -1;
            }
            if (slot != TOMBSTONE) {
                int storedHash = (int) (slot >>> 32);
                if (storedHash == hash) {
                    return (int) (slot & 0xFFFFFFFFL) - 1;
                }
            }
            idx = (idx + 1) % capacity;
            if (idx == start) {
                return -1;
            }
        }
    }

    /**
     * Returns every keyId stored under this hash (there can be more than one when a different key
     * produces the same 32-bit hash), or an empty array.
     */
    public int[] getAllKeyIds(int hash) {
        int[] found = new int[4];
        int count = 0;
        int idx = (hash & 0x7FFFFFFF) % capacity;
        int start = idx;
        while (true) {
            long slot = slots[idx];
            if (slot == EMPTY) {
                break;
            }
            if (slot != TOMBSTONE && (int) (slot >>> 32) == hash) {
                if (count == found.length) {
                    found = java.util.Arrays.copyOf(found, found.length * 2);
                }
                found[count++] = (int) (slot & 0xFFFFFFFFL) - 1;
            }
            idx = (idx + 1) % capacity;
            if (idx == start) {
                break;
            }
        }
        return java.util.Arrays.copyOf(found, count);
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
         * Puts a hash -> keyId mapping. The same (hash, keyId) pair is stored once. A different keyId
         * under the same hash (a 32-bit collision between two keys) is stored as its own slot so that
         * no key is silently lost.
         */
        public boolean put(int hash, int keyId) {
            if (size >= capacity * MAX_LOAD_FACTOR) {
                rehash();
            }
            int idx = (hash & 0x7FFFFFFF) % capacity;
            while (true) {
                long slot = slots[idx];
                if (slot == EMPTY || slot == TOMBSTONE) {
                    slots[idx] = ((long) hash << 32) | ((long) keyId + 1);
                    size++;
                    return true;
                }
                int storedHash = (int) (slots[idx] >>> 32);
                int storedKeyId = (int) (slots[idx] & 0xFFFFFFFFL) - 1;
                if (storedHash == hash && storedKeyId == keyId) {
                    return true; // already present
                }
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
    public void writeTo(DataOutput out) throws IOException {
        out.writeInt(capacity);
        out.writeInt(size);
        for (long slot : slots) {
            out.writeLong(slot);
        }
    }

    public static OpenAddressingIntMap readFrom(DataInput in) throws IOException {
        int capacity = in.readInt();
        int size = in.readInt();
        long[] slots = new long[capacity];
        for (int i = 0; i < capacity; i++) {
            slots[i] = in.readLong();
        }
        return new OpenAddressingIntMap(slots, size);
    }
}
