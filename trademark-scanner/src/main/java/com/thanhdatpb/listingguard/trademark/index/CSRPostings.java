package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.Arrays;

/**
 * CSR (Compressed Sparse Row) postings: keyId -> sorted int[] of recordIds.
 * Built in two passes: count per key -> prefix sum -> fill.
 * Memory: int[] starts (numKeys + 1) + int[] postings (total hits).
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
     * Builder for two-pass CSR construction.
     */
    public static class Builder {
        private final int numKeys;
        private final int[] counts;      // pass 1: count per key
        private final int[][] buckets;   // temporary storage per key (use ArrayList internally)

        public Builder(int numKeys) {
            this.numKeys = numKeys;
            this.counts = new int[numKeys];
            this.buckets = new int[numKeys][];
            for (int i = 0; i < numKeys; i++) {
                buckets[i] = new int[0];
            }
        }

        /**
         * Adds a posting for a key. Called during first pass.
         */
        public void add(int keyId, int recordId) {
            counts[keyId]++;
            int[] bucket = buckets[keyId];
            int[] newBucket = Arrays.copyOf(bucket, bucket.length + 1);
            newBucket[bucket.length] = recordId;
            buckets[keyId] = newBucket;
        }

        /**
         * Builds the CSR postings from collected data.
         */
        public CSRPostings build() {
            int[] starts = new int[numKeys + 1];
            for (int i = 0; i < numKeys; i++) {
                starts[i + 1] = starts[i] + buckets[i].length;
            }
            int total = starts[numKeys];
            int[] postings = new int[total];

            // Fill postings
            int[] pos = new int[numKeys];
            System.arraycopy(starts, 0, pos, 0, numKeys);

            for (int keyId = 0; keyId < numKeys; keyId++) {
                int[] bucket = buckets[keyId];
                for (int recordId : bucket) {
                    postings[pos[keyId]++] = recordId;
                }
            }

            // Sort each key's postings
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
