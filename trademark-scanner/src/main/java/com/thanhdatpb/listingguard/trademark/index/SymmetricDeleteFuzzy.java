package com.thanhdatpb.listingguard.trademark.index;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Symmetric-delete fuzzy index on tokens (not whole phrases).
 * 
 * Design (per in-memory-index-design.v1.md):
 * - Index deletes of TOKENS (distinct words), not whole phrases.
 * - Length-adaptive distance: len <=4 -> exact only; 5-8 -> d=1; >=9 -> d=2.
 * - Store deletes as 64-bit hash -> CSR postings of token ids.
 * - Always verify candidates with real Damerau-Levenshtein.
 * 
 * Memory: postings cost = total generated deletes x 4 B + unique hashes x ~17 B.
 * Budget target <= 1 GB for fuzzy.
 */
public final class SymmetricDeleteFuzzy {

    private final OpenAddressingIntMap deleteMap; // hash -> tokenId (via CSRPostings)
    private final CSRPostings deletePostings;     // hash -> tokenIds
    private final KeyArena tokenArena;             // token strings
    private final int maxDistance;                 // max edit distance for fuzzy (2)

    private SymmetricDeleteFuzzy(OpenAddressingIntMap deleteMap, CSRPostings deletePostings,
                                 KeyArena tokenArena, int maxDistance) {
        this.deleteMap = deleteMap;
        this.deletePostings = deletePostings;
        this.tokenArena = tokenArena;
        this.maxDistance = maxDistance;
    }

    /**
     * Distance function: len <=4 -> 0 (exact only), 5-8 -> 1, >=9 -> 2.
     */
    public static int maxDistanceForLength(int len) {
        if (len <= 4) return 0;
        if (len <= 8) return 1;
        return 2;
    }

    /**
     * Generates all deletes for a token up to max distance.
     * For distance 1: all strings with one char removed.
     * For distance 2: all strings with two chars removed (combination of two positions).
     */
    public static List<String> generateDeletes(String token, int maxDist) {
        List<String> deletes = new ArrayList<>();
        int len = token.length();
        if (maxDist <= 0 || len <= 1) {
            return deletes;
        }
        // Distance 1: remove one char at each position
        for (int i = 0; i < len; i++) {
            deletes.add(token.substring(0, i) + token.substring(i + 1));
        }
        // Distance 2: remove two chars (all combinations of two positions)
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
     * FNV-1a 64-bit hash for deletes.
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
     * Damerau-Levenshtein distance (optimal string alignment).
     * Returns true if distance <= maxDist.
     */
    public static boolean withinDistance(String a, String b, int maxDist) {
        if (a == null || b == null) return false;
        // Case-insensitive comparison for trademark matching
        String lowerA = a.toLowerCase(Locale.ROOT);
        String lowerB = b.toLowerCase(Locale.ROOT);
        if (lowerA.equals(lowerB)) return true;
        int lenA = lowerA.length();
        int lenB = lowerB.length();
        if (Math.abs(lenA - lenB) > maxDist) return false;
        if (maxDist == 0) return lowerA.equals(lowerB);
        
        // Optimal string alignment distance (restricted Damerau-Levenshtein)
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
     * Fuzzy lookup: finds token ids in the index that are within maxDist of the query token.
     * Returns list of tokenIds (from the main index) that match.
     */
    public List<Integer> fuzzyLookup(String queryToken) {
        int maxDist = maxDistanceForLength(queryToken.length());
        if (maxDist == 0) {
            // Exact only
            long hash = hash64(queryToken);
            int tokenId = deleteMap.getKeyId((int) hash);
            if (tokenId >= 0) {
                return List.of(tokenId);
            }
            return Collections.emptyList();
        }

        // Generate deletes for query token
        List<String> deletes = generateDeletes(queryToken, maxDist);
        List<Integer> candidateTokenIds = new ArrayList<>();

        for (String del : deletes) {
            long hash = hash64(del);
            int idx = deleteMap.getKeyId((int) (hash & 0xFFFFFFFF));
            if (idx >= 0) {
                int[] postings = deletePostings.getPostings(idx);
                for (int tokenId : postings) {
                    if (!candidateTokenIds.contains(tokenId)) {
                        candidateTokenIds.add(tokenId);
                    }
                }
            }
        }

        // Verify with real Damerau-Levenshtein
        String query = queryToken.toLowerCase(java.util.Locale.ROOT);
        List<Integer> verified = new ArrayList<>();
        for (int tokenId : candidateTokenIds) {
            String token = tokenArena.getKey(tokenId);
            if (withinDistance(query, token, maxDistanceForLength(query.length()))) {
                verified.add(tokenId);
            }
        }
        return verified;
    }
}