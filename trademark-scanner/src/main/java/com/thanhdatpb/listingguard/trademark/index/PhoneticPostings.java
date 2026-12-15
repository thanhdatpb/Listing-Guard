package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.Arrays;

/**
 * CSR postings for a phonetic sub-key, retaining the token id beside each record id.
 *
 * <p>The token id is needed when a sub-key is larger than the query cap: those postings are
 * verified with {@code SoundAlikeMatcher} instead of being silently discarded. Records and token
 * ids are sorted as pairs by record id within each row.</p>
 */
final class PhoneticPostings {

    private final int[] starts;
    private final long[] pairs;
    private final int numKeys;

    private PhoneticPostings(int[] starts, long[] pairs, int numKeys) {
        this.starts = starts;
        this.pairs = pairs;
        this.numKeys = numKeys;
    }

    int start(int keyId) {
        return starts[keyId];
    }

    int end(int keyId) {
        return starts[keyId + 1];
    }

    int recordId(int postingIndex) {
        return (int) (pairs[postingIndex] >> 32);
    }

    int tokenId(int postingIndex) {
        return (int) pairs[postingIndex];
    }

    int totalPostings() {
        return pairs.length;
    }

    void writeTo(DataOutput out) throws IOException {
        out.writeInt(numKeys);
        out.writeInt(pairs.length);
        for (int start : starts) {
            out.writeInt(start);
        }
        for (long pair : pairs) {
            out.writeLong(pair);
        }
    }

    static PhoneticPostings readFrom(DataInput in) throws IOException {
        int numKeys = in.readInt();
        int postingCount = in.readInt();
        int[] starts = new int[numKeys + 1];
        for (int i = 0; i <= numKeys; i++) {
            starts[i] = in.readInt();
        }
        long[] pairs = new long[postingCount];
        for (int i = 0; i < postingCount; i++) {
            pairs[i] = in.readLong();
        }
        return new PhoneticPostings(starts, pairs, numKeys);
    }

    static final class Builder {
        private int[] keyIds;
        private int[] recordIds;
        private int[] tokenIds;
        private int count;

        Builder(int expectedPostings) {
            int capacity = Math.max(16, expectedPostings);
            this.keyIds = new int[capacity];
            this.recordIds = new int[capacity];
            this.tokenIds = new int[capacity];
        }

        void add(int keyId, int recordId, int tokenId) {
            if (count == keyIds.length) {
                int nextLength = keyIds.length * 2;
                keyIds = Arrays.copyOf(keyIds, nextLength);
                recordIds = Arrays.copyOf(recordIds, nextLength);
                tokenIds = Arrays.copyOf(tokenIds, nextLength);
            }
            keyIds[count] = keyId;
            recordIds[count] = recordId;
            tokenIds[count] = tokenId;
            count++;
        }

        PhoneticPostings build(int numKeys) {
            int[] starts = new int[numKeys + 1];
            for (int i = 0; i < count; i++) {
                starts[keyIds[i] + 1]++;
            }
            for (int i = 0; i < numKeys; i++) {
                starts[i + 1] += starts[i];
            }

            long[] pairs = new long[count];
            int[] cursor = Arrays.copyOf(starts, numKeys);
            for (int i = 0; i < count; i++) {
                pairs[cursor[keyIds[i]]++] = encode(recordIds[i], tokenIds[i]);
            }
            for (int i = 0; i < numKeys; i++) {
                int start = starts[i];
                int end = starts[i + 1];
                if (end - start > 1) {
                    Arrays.sort(pairs, start, end);
                }
            }
            return new PhoneticPostings(starts, pairs, numKeys);
        }
    }

    private static long encode(int recordId, int tokenId) {
        return ((long) recordId << 32) | (tokenId & 0xffffffffL);
    }
}
