package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

/**
 * Symmetric-delete fuzzy index on tokens (not whole phrases).
 *
 * <p>Design (per in-memory-index-design.v1.md):
 * <ul>
 *   <li>Index deletes of TOKENS (distinct words), not whole phrases; phrase match is assembled from token hits.</li>
 *   <li>Length-adaptive distance: len &le;4 -> exact only; 5-8 -> d=1; &ge;9 -> d=2.</li>
 *   <li>Delete keys are stored as packed 64-bit entries {@code (hash32 << 32) | tokenId} in one sorted
 *       primitive array (8 bytes per delete, no object per hash), with CSR row starts per distinct hash.
 *       A 32-bit collision between two different delete keys only merges their candidate rows; the real
 *       Damerau-Levenshtein verification removes such false candidates.</li>
 *   <li>Always verify candidates with real Damerau-Levenshtein (optimal string alignment).</li>
 * </ul>
 *
 * <p>Completeness: a query token q matches an indexed token t iff OSA(q, t) &le; maxDistanceForLength(len(q)).
 * For every such pair the symmetric-delete invariant (each edit deletes at most one character from each
 * side) guarantees a common delete key in the two distance budgets, so the candidate set produced here is
 * never missing a pair that the brute-force distance scan would return; the verification step removes
 * every candidate that is not really within the budget.
 */
public final class SymmetricDeleteFuzzy {

    private final long[] packed;     // sorted: (hash32 << 32) | tokenId, signed long order groups equal hash32
    private final int numRows;       // distinct delete-key hashes
    private final int[] rowStarts;   // numRows + 1 entries into packed
    private final KeyArena tokenArena;

    private SymmetricDeleteFuzzy(long[] packed, int numRows, int[] rowStarts, KeyArena tokenArena) {
        this.packed = packed;
        this.numRows = numRows;
        this.rowStarts = rowStarts;
        this.tokenArena = tokenArena;
    }

    /**
     * Distance function: len &le;4 -> 0 (exact only), 5-8 -> 1, &ge;9 -> 2.
     */
    public static int maxDistanceForLength(int len) {
        if (len <= 4) return 0;
        if (len <= 8) return 1;
        return 2;
    }

    /**
     * Generates all deletes for a token up to max distance.
     * For distance 1: all strings with one char removed.
     * For distance 2: also all strings with two chars removed (duplicates included, e.g. repeated letters).
     */
    public static List<String> generateDeletes(String token, int maxDist) {
        List<String> deletes = new ArrayList<>();
        int len = token.length();
        if (maxDist <= 0 || len <= 1) {
            return deletes;
        }
        for (int i = 0; i < len; i++) {
            deletes.add(token.substring(0, i) + token.substring(i + 1));
        }
        if (maxDist >= 2) {
            for (int i = 0; i < len; i++) {
                for (int j = i + 1; j < len; j++) {
                    deletes.add(token.substring(0, i) + token.substring(i + 1, j) + token.substring(j + 1));
                }
            }
        }
        return deletes;
    }

    /**
     * FNV-1a 64-bit hash over the UTF-16 code units.
     */
    public static long hash64(String s) {
        long hash = 0xCBF29CE484222325L;
        for (int i = 0; i < s.length(); i++) {
            hash ^= s.charAt(i);
            hash *= 0x100000001B3L;
        }
        return hash;
    }

    /**
     * Mixed 32-bit projection of {@link #hash64(String)} used as the delete-row key.
     */
    static int hash32(String s) {
        long h = hash64(s);
        return (int) (h ^ (h >>> 32));
    }

    /**
     * Damerau-Levenshtein distance (optimal string alignment).
     * Returns true if distance <= maxDist. Case-insensitive.
     */
    public static boolean withinDistance(String a, String b, int maxDist) {
        if (a == null || b == null) return false;
        String lowerA = a.toLowerCase(Locale.ROOT);
        String lowerB = b.toLowerCase(Locale.ROOT);
        if (lowerA.equals(lowerB)) return true;
        int lenA = lowerA.length();
        int lenB = lowerB.length();
        if (Math.abs(lenA - lenB) > maxDist) return false;
        if (maxDist == 0) return false; // not equal and no edits allowed

        int[][] dp = new int[lenA + 1][lenB + 1];
        for (int i = 0; i <= lenA; i++) dp[i][0] = i;
        for (int j = 0; j <= lenB; j++) dp[0][j] = j;

        for (int i = 1; i <= lenA; i++) {
            for (int j = 1; j <= lenB; j++) {
                int cost = (lowerA.charAt(i - 1) == lowerB.charAt(j - 1)) ? 0 : 1;
                dp[i][j] = Math.min(
                    Math.min(dp[i - 1][j] + 1,      // deletion
                             dp[i][j - 1] + 1),     // insertion
                    dp[i - 1][j - 1] + cost);       // substitution
                if (i > 1 && j > 1 && lowerA.charAt(i - 1) == lowerB.charAt(j - 2)
                        && lowerA.charAt(i - 2) == lowerB.charAt(j - 1)) {
                    dp[i][j] = Math.min(dp[i][j], dp[i - 2][j - 2] + 1); // transposition
                }
            }
        }
        return dp[lenA][lenB] <= maxDist;
    }

    /**
     * Builds the fuzzy index over the first {@code numTokens} keys of the arena (the phrase keys that may
     * follow in the arena are never fuzzy-indexed).
     */
    public static SymmetricDeleteFuzzy build(KeyArena tokenArena, int numTokens) {
        long[] entries = new long[Math.max(16, numTokens * 2)];
        int n = 0;
        for (int tokenId = 0; tokenId < numTokens; tokenId++) {
            String token = tokenArena.getKey(tokenId);
            int maxDist = maxDistanceForLength(token.length());
            if (n == entries.length) {
                entries = Arrays.copyOf(entries, entries.length * 2);
            }
            entries[n++] = pack(hash32(token), tokenId);
            if (maxDist > 0) {
                List<String> deletes = generateDeletes(token, maxDist);
                for (String del : deletes) {
                    if (n == entries.length) {
                        entries = Arrays.copyOf(entries, entries.length * 2);
                    }
                    entries[n++] = pack(hash32(del), tokenId);
                }
            }
        }
        long[] packed = Arrays.copyOf(entries, n);
        Arrays.sort(packed);
        int[] rowStarts = rowStarts(packed);
        return new SymmetricDeleteFuzzy(packed, rowStarts.length - 1, rowStarts, tokenArena);
    }

    private static long pack(int hash32, int tokenId) {
        return (((long) hash32) << 32) | (tokenId & 0xFFFFFFFFL);
    }

    /** Row starts: one row per distinct hash32 in the sorted packed array. */
    private static int[] rowStarts(long[] packed) {
        if (packed.length == 0) {
            return new int[]{0};
        }
        int[] starts = new int[16];
        int rows = 0;
        starts[rows++] = 0;
        for (int i = 1; i < packed.length; i++) {
            if (hashOf(packed[i]) != hashOf(packed[i - 1])) {
                if (rows == starts.length) {
                    starts = Arrays.copyOf(starts, starts.length * 2);
                }
                starts[rows++] = i;
            }
        }
        if (rows == starts.length) {
            starts = Arrays.copyOf(starts, starts.length + 1);
        }
        starts[rows] = packed.length;
        return Arrays.copyOf(starts, rows + 1);
    }

    private static int hashOf(long packedEntry) {
        return (int) (packedEntry >> 32);
    }

    /**
     * Fuzzy lookup: all token ids of the index within the length-adaptive Damerau-Levenshtein
     * distance of the query token. The list is sorted by token id.
     */
    public List<Integer> fuzzyLookup(String queryToken) {
        if (queryToken == null) {
            return Collections.emptyList();
        }
        String q = queryToken.toLowerCase(Locale.ROOT);
        int maxDist = maxDistanceForLength(q.length());

        IntOpenHashSet candidates = new IntOpenHashSet();
        collectRow(candidates, q);
        if (maxDist > 0) {
            List<String> deletes = generateDeletes(q, maxDist);
            for (String del : deletes) {
                collectRow(candidates, del);
            }
        }

        int[] verified = new int[candidates.size()];
        int count = 0;
        for (int tokenId : candidates) {
            if (withinDistance(q, tokenArena.getKey(tokenId), maxDist)) {
                verified[count++] = tokenId;
            }
        }
        int[] result = Arrays.copyOf(verified, count);
        Arrays.sort(result);
        List<Integer> ids = new ArrayList<>(result.length);
        for (int id : result) {
            ids.add(id);
        }
        return ids;
    }

    private void collectRow(IntOpenHashSet candidates, String deleteKey) {
        int row = rowOf(hash32(deleteKey));
        if (row < 0) {
            return;
        }
        for (int i = rowStarts[row]; i < rowStarts[row + 1]; i++) {
            candidates.add((int) packed[i]);
        }
    }

    /** Index of the row for a hash, or -1 when no delete key has that hash. Binary search over the rows. */
    private int rowOf(int hash) {
        long h32s = hash; // sign-extended, matches the packed layout
        int low = 0;
        int high = numRows - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            int midHash = hashOf(packed[rowStarts[mid]]);
            if (midHash < hash) {
                low = mid + 1;
            } else if (midHash > hash) {
                high = mid - 1;
            } else {
                return mid;
            }
        }
        return -1;
    }

    /**
     * Number of distinct delete-key rows (including exact token rows).
     */
    public int numRows() {
        return numRows;
    }

    /**
     * Total delete postings (entries in the packed array).
     */
    public int totalDeletePostings() {
        return packed.length;
    }

    // Serialization: the token arena is written by the owning index and passed back on read.

    public void writeTo(DataOutput out) throws IOException {
        out.writeInt(packed.length);
        for (long entry : packed) {
            out.writeLong(entry);
        }
    }

    public static SymmetricDeleteFuzzy readFrom(DataInput in, KeyArena tokenArena) throws IOException {
        int len = in.readInt();
        long[] packed = new long[len];
        for (int i = 0; i < len; i++) {
            packed[i] = in.readLong();
        }
        int[] rowStarts = rowStarts(packed);
        return new SymmetricDeleteFuzzy(packed, rowStarts.length - 1, rowStarts, tokenArena);
    }
}
