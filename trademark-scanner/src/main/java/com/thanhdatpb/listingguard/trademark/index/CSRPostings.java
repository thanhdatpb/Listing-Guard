package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.Arrays;

/**
 * CSR (Compressed Sparse Row) postings: keyId -> sorted int[] of recordIds.
 * Built in two passes as the design requires (in-memory-index-design.v1.md): the pairs are collected
 * first, then pass 1 counts per key, prefix-sums the starts, and pass 2 fills the postings array.
 * Memory: int[] starts (numKeys + 1) + int[] postings (total hits) + the collected pairs until build.
 */
public final class CSRPostings {

    private final int[] starts;    // length = numKeys + 1, starts[keyId] = start index in postings
    private final int[] postings;  // concatenated sorted recordIds
    private final int numKeys;

    private CSRPostings(int[] starts, int[] postings, int numKeys) {
        this.starts = starts;
        this.postings = postings;
        this.numKeys = numKeys;
    }

    public int numKeys() {
        return numKeys;
    }

    public int totalPostings() {
        return postings.length;
    }

    /**
     * Returns the postings (recordIds) for a given keyId as a copy.
     */
    public int[] getPostings(int keyId) {
        int start = starts[keyId];
        int end = starts[keyId + 1];
        return Arrays.copyOfRange(postings, start, end);
    }

    /**
     * Returns the number of postings for a keyId.
     */
    public int postingCount(int keyId) {
        return starts[keyId + 1] - starts[keyId];
    }

    public int[] starts() {
        return starts;
    }

    public int[] postings() {
        return postings;
    }

    /**
     * Builder that collects (keyId, recordId) pairs and builds the CSR structure in two passes.
     */
    public static class Builder {
        private final int numKeys;
        private int[] keyBuf;   // growable parallel array of keyIds
        private int[] valBuf;   // growable parallel array of recordIds
        private int count;

        public Builder(int numKeys) {
            this.numKeys = numKeys;
            this.keyBuf = new int[64];
            this.valBuf = new int[64];
        }

        /**
         * Adds a posting for a key.
         */
        public void add(int keyId, int recordId) {
            if (count == keyBuf.length) {
                keyBuf = Arrays.copyOf(keyBuf, keyBuf.length * 2);
                valBuf = Arrays.copyOf(valBuf, valBuf.length * 2);
            }
            keyBuf[count] = keyId;
            valBuf[count] = recordId;
            count++;
        }

        /**
         * Builds the CSR postings from the collected pairs.
         */
        public CSRPostings build() {
            int[] starts = new int[numKeys + 1];
            // pass 1: count per key, then prefix sum
            for (int i = 0; i < count; i++) {
                starts[keyBuf[i] + 1]++;
            }
            for (int i = 0; i < numKeys; i++) {
                starts[i + 1] += starts[i];
            }
            int[] postings = new int[count];
            // pass 2: fill
            int[] cursor = Arrays.copyOf(starts, numKeys);
            for (int i = 0; i < count; i++) {
                postings[cursor[keyBuf[i]]++] = valBuf[i];
            }
            // sort each key's range
            for (int i = 0; i < numKeys; i++) {
                int start = starts[i];
                int end = starts[i + 1];
                if (end - start > 1) {
                    Arrays.sort(postings, start, end);
                }
            }
            return new CSRPostings(starts, postings, numKeys);
        }
    }

    // Serialization
    public void writeTo(DataOutput out) throws IOException {
        out.writeInt(numKeys);
        out.writeInt(postings.length);
        for (int s : starts) {
            out.writeInt(s);
        }
        for (int p : postings) {
            out.writeInt(p);
        }
    }

    public static CSRPostings readFrom(DataInput in) throws IOException {
        int numKeys = in.readInt();
        int postingsLen = in.readInt();
        int[] starts = new int[numKeys + 1];
        for (int i = 0; i <= numKeys; i++) {
            starts[i] = in.readInt();
        }
        int[] postings = new int[postingsLen];
        for (int i = 0; i < postingsLen; i++) {
            postings[i] = in.readInt();
        }
        return new CSRPostings(starts, postings, numKeys);
    }
}
