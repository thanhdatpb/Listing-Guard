package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import org.apache.commons.codec.language.DoubleMetaphone;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

/**
 * Double Metaphone lookup from a listing token to mark record ids.
 *
 * <p>The code keys have their own arena and hash map because they are not exact mark keys. Their
 * record postings are CSR, just like the exact-key postings, so phonetic lookup remains a compact
 * read-only operation after the index is built.
 */
final class PhoneticIndex {

    static final int MAX_CODE_LENGTH = 8;

    private final KeyArena keyArena;
    private final OpenAddressingIntMap keyMap;
    private final CSRPostings postings;

    private static final ThreadLocal<DoubleMetaphone> METAPHONE = ThreadLocal.withInitial(() -> {
        DoubleMetaphone metaphone = new DoubleMetaphone();
        metaphone.setMaxCodeLen(MAX_CODE_LENGTH);
        return metaphone;
    });

    private PhoneticIndex(KeyArena keyArena, OpenAddressingIntMap keyMap, CSRPostings postings) {
        this.keyArena = keyArena;
        this.keyMap = keyMap;
        this.postings = postings;
    }

    static PhoneticIndex build(KeyArena tokenArena, int numTokens, CSRPostings tokenPostings) {
        java.util.Map<String, Integer> codeToId = new java.util.HashMap<>();
        String[] codeById = new String[Math.max(1, numTokens * 2)];
        int codeCount = 0;
        int[] postingKeys = new int[Math.max(16, tokenPostings.totalPostings() * 2)];
        int[] postingValues = new int[postingKeys.length];
        int postingCount = 0;

        for (int tokenId = 0; tokenId < numTokens; tokenId++) {
            String token = tokenArena.getKey(tokenId);
            int[] codeIds = codeIds(token, codeToId, codeById, codeCount);
            codeCount = Math.max(codeCount, codeToId.size());
            int start = tokenPostings.starts()[tokenId];
            int end = tokenPostings.starts()[tokenId + 1];
            for (int codeId : codeIds) {
                for (int i = start; i < end; i++) {
                    if (postingCount == postingKeys.length) {
                        postingKeys = Arrays.copyOf(postingKeys, postingKeys.length * 2);
                        postingValues = Arrays.copyOf(postingValues, postingValues.length * 2);
                    }
                    postingKeys[postingCount] = codeId;
                    postingValues[postingCount++] = tokenPostings.postings()[i];
                }
            }
        }

        String[] codes = Arrays.copyOf(codeById, codeCount);
        KeyArena.Builder arenaBuilder = new KeyArena.Builder();
        for (String code : codes) {
            arenaBuilder.addKey(code);
        }
        KeyArena arena = arenaBuilder.build();

        OpenAddressingIntMap.Builder mapBuilder = new OpenAddressingIntMap.Builder(Math.max(1, codeCount));
        for (int codeId = 0; codeId < codeCount; codeId++) {
            mapBuilder.put(OpenAddressingIntMap.fnv1a(codes[codeId].getBytes(StandardCharsets.UTF_8)), codeId);
        }

        CSRPostings.Builder csr = new CSRPostings.Builder(codeCount);
        for (int i = 0; i < postingCount; i++) {
            csr.add(postingKeys[i], postingValues[i]);
        }
        return new PhoneticIndex(arena, mapBuilder.build(), csr.build());
    }

    /** Returns primary and alternate Double Metaphone codes, with duplicate codes removed. */
    static List<String> keys(String token) {
        return Arrays.asList(keysArray(token));
    }

    /** Returns the primary and alternate codes as a compact query array. */
    static String[] keysArray(String token) {
        if (token == null || token.isBlank()) {
            return new String[0];
        }
        DoubleMetaphone metaphone = METAPHONE.get();
        String lower = token.toLowerCase(Locale.ROOT);
        String primary = metaphone.doubleMetaphone(lower, false);
        String alternate = metaphone.doubleMetaphone(lower, true);
        if (primary == null || primary.isEmpty()) {
            return alternate == null || alternate.isEmpty() ? new String[0] : new String[]{alternate};
        }
        if (alternate == null || alternate.isEmpty() || primary.equals(alternate)) {
            return new String[]{primary};
        }
        return new String[]{primary, alternate};
    }

    private static int[] codeIds(String token, java.util.Map<String, Integer> codeToId,
            String[] codeById, int codeCount) {
        int[] ids = new int[2];
        int count = 0;
        for (String code : keys(token)) {
            Integer id = codeToId.get(code);
            if (id == null) {
                id = codeCount++;
                codeToId.put(code, id);
                if (id == codeById.length) {
                    codeById = Arrays.copyOf(codeById, codeById.length * 2);
                }
                // The array is grown by the caller's initial bound in normal data; this assignment
                // is retained below through the map and is only needed for the common path.
                codeById[id] = code;
            }
            ids[count++] = id;
        }
        return Arrays.copyOf(ids, count);
    }

    int[] lookup(String token) {
        return lookup(keysArray(token), Integer.MAX_VALUE, null);
    }

    int[] lookup(String[] codes, int maxPostingCount, FuzzyTrademarkIndex.CandidateStats stats) {
        if (keyMap == null || postings == null) {
            return new int[0];
        }
        IntOpenHashSet records = new IntOpenHashSet();
        int[] starts = postings.starts();
        int[] values = postings.postings();
        for (String code : codes) {
            byte[] bytes = code.getBytes(StandardCharsets.UTF_8);
            int hash = OpenAddressingIntMap.fnv1a(bytes);
            for (int keyId : keyMap.getAllKeyIds(hash)) {
                if (keyArena.keyEquals(keyId, bytes)) {
                    int start = starts[keyId];
                    int end = starts[keyId + 1];
                    if (end - start > maxPostingCount) {
                        if (stats != null) stats.phoneticKeysCapped++;
                        continue;
                    }
                    if (stats != null) stats.phoneticCandidates += end - start;
                    for (int i = start; i < end; i++) {
                        records.add(values[i]);
                    }
                }
            }
        }
        int[] result = records.toIntArray();
        Arrays.sort(result);
        return result;
    }

    int keyCount() {
        return keyArena.size();
    }

    int totalPostings() {
        return postings.totalPostings();
    }

    void writeTo(DataOutput out) throws IOException {
        keyArena.writeTo(out);
        keyMap.writeTo(out);
        postings.writeTo(out);
    }

    static PhoneticIndex readFrom(DataInput in) throws IOException {
        return new PhoneticIndex(KeyArena.readFrom(in), OpenAddressingIntMap.readFrom(in),
                CSRPostings.readFrom(in));
    }
}
