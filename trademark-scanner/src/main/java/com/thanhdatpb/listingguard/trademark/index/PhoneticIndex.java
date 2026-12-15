package com.thanhdatpb.listingguard.trademark.index;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.thanhdatpb.listingguard.trademark.match.SoundAlikeMatcher;
import com.thanhdatpb.listingguard.trademark.normalize.EnhancedNormalizer;

import org.apache.commons.codec.language.DoubleMetaphone;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

/**
 * Double Metaphone lookup from a listing token to mark record ids.
 *
 * <p>Each primary and alternate code is split into sub-keys by the Step 2 skeleton length and its
 * first skeleton letter. A query searches the exact length plus its adjacent buckets and the small
 * phonetic-equivalent first-letter family. This keeps popular short codes bounded without dropping
 * a code. If a sub-key is still larger than the caller's cap, its token-aligned postings are checked
 * with {@link SoundAlikeMatcher} directly.</p>
 */
final class PhoneticIndex {

    static final int MAX_CODE_LENGTH = 8;
    private static final char SUB_KEY_SEPARATOR = '\u001f';

    private final KeyArena tokenArena;
    private final KeyArena keyArena;
    private final OpenAddressingIntMap keyMap;
    private final PhoneticPostings postings;
    private static final SoundAlikeMatcher DIRECT_MATCHER =
            new SoundAlikeMatcher(com.thanhdatpb.listingguard.trademark.match.CommonWordFilter.shipped());

    private static final ThreadLocal<DoubleMetaphone> METAPHONE = ThreadLocal.withInitial(() -> {
        DoubleMetaphone metaphone = new DoubleMetaphone();
        metaphone.setMaxCodeLen(MAX_CODE_LENGTH);
        return metaphone;
    });

    private PhoneticIndex(KeyArena tokenArena, KeyArena keyArena, OpenAddressingIntMap keyMap,
                          PhoneticPostings postings) {
        this.tokenArena = tokenArena;
        this.keyArena = keyArena;
        this.keyMap = keyMap;
        this.postings = postings;
    }

    static PhoneticIndex build(KeyArena tokenArena, int numTokens, CSRPostings tokenPostings) {
        Map<String, Integer> subKeyToId = new HashMap<>();
        List<String> subKeys = new ArrayList<>();
        int expectedPostings = tokenPostings.totalPostings() > Integer.MAX_VALUE / 2
                ? Integer.MAX_VALUE - 8
                : Math.max(16, tokenPostings.totalPostings() * 2);
        PhoneticPostings.Builder postingBuilder = new PhoneticPostings.Builder(expectedPostings);
        int[] tokenPostingStarts = tokenPostings.starts();
        int[] tokenPostingValues = tokenPostings.postings();

        for (int tokenId = 0; tokenId < numTokens; tokenId++) {
            String token = tokenArena.getKey(tokenId);
            String skeleton = EnhancedNormalizer.skeleton(token);
            if (skeleton.isEmpty()) {
                continue;
            }
            String[] codes = keysArray(token);
            int start = tokenPostingStarts[tokenId];
            int end = tokenPostingStarts[tokenId + 1];
            for (String code : codes) {
                int codeLength = skeleton.length();
                char firstLetter = skeleton.charAt(0);
                String subKey = subKey(code, codeLength, firstLetter);
                Integer subKeyId = subKeyToId.get(subKey);
                if (subKeyId == null) {
                    subKeyId = subKeys.size();
                    subKeyToId.put(subKey, subKeyId);
                    subKeys.add(subKey);
                }
                for (int i = start; i < end; i++) {
                    postingBuilder.add(subKeyId, tokenPostingValues[i], tokenId);
                }
            }
        }

        KeyArena.Builder arenaBuilder = new KeyArena.Builder();
        for (String subKey : subKeys) {
            arenaBuilder.addKey(subKey);
        }
        KeyArena subKeyArena = arenaBuilder.build();
        OpenAddressingIntMap.Builder mapBuilder = new OpenAddressingIntMap.Builder(Math.max(1, subKeys.size()));
        for (int subKeyId = 0; subKeyId < subKeys.size(); subKeyId++) {
            mapBuilder.put(OpenAddressingIntMap.fnv1a(
                    subKeys.get(subKeyId).getBytes(StandardCharsets.UTF_8)), subKeyId);
        }
        return new PhoneticIndex(tokenArena, subKeyArena, mapBuilder.build(),
                postingBuilder.build(subKeys.size()));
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

    int[] lookup(String token) {
        return lookup(keysArray(token), token, Integer.MAX_VALUE, null);
    }

    int[] lookup(String[] codes, int maxPostingCount, FuzzyTrademarkIndex.CandidateStats stats) {
        return lookup(codes, null, maxPostingCount, stats);
    }

    int[] lookup(String[] codes, String queryToken, int maxPostingCount,
                 FuzzyTrademarkIndex.CandidateStats stats) {
        if (keyMap == null || postings == null || codes == null || codes.length == 0) {
            return new int[0];
        }
        String skeleton = queryToken == null ? "" : EnhancedNormalizer.skeleton(queryToken);
        if (skeleton.isEmpty()) {
            return new int[0];
        }
        IntOpenHashSet records = new IntOpenHashSet();
        for (String code : codes) {
            for (int length = Math.max(0, skeleton.length() - 1);
                    length <= skeleton.length() + 1; length++) {
                for (char firstLetter : firstLetterFamilies(skeleton.charAt(0))) {
                    lookupSubKey(subKey(code, length, firstLetter), queryToken,
                            maxPostingCount, stats, records);
                }
            }
        }
        int[] result = records.toIntArray();
        Arrays.sort(result);
        return result;
    }

    private void lookupSubKey(String subKey, String queryToken, int maxPostingCount,
                              FuzzyTrademarkIndex.CandidateStats stats, IntOpenHashSet records) {
        byte[] bytes = subKey.getBytes(StandardCharsets.UTF_8);
        int hash = OpenAddressingIntMap.fnv1a(bytes);
        for (int keyId : keyMap.getAllKeyIds(hash)) {
            if (!keyArena.keyEquals(keyId, bytes)) {
                continue;
            }
            int start = postings.start(keyId);
            int end = postings.end(keyId);
            int rowLength = end - start;
            if (stats != null) {
                stats.phoneticCandidates += rowLength;
            }
            if (rowLength <= maxPostingCount || queryToken == null) {
                for (int i = start; i < end; i++) {
                    records.add(postings.recordId(i));
                }
                continue;
            }

            if (stats != null) {
                stats.phoneticKeysOverCap++;
                stats.phoneticDirectVerifications += rowLength;
            }
            for (int i = start; i < end; i++) {
                String markToken = tokenArena.getKey(postings.tokenId(i));
                if (DIRECT_MATCHER.isSoundAlike(queryToken, markToken)) {
                    records.add(postings.recordId(i));
                }
            }
        }
    }

    private static String subKey(String code, int skeletonLength, char firstLetter) {
        return code + SUB_KEY_SEPARATOR + skeletonLength + SUB_KEY_SEPARATOR + firstLetter;
    }

    private static char[] firstLetterFamilies(char firstLetter) {
        return switch (firstLetter) {
            case 'f' -> new char[]{'f', 'p'};
            case 'p' -> new char[]{'p', 'f'};
            case 'c' -> new char[]{'c', 'k'};
            case 'k' -> new char[]{'k', 'c'};
            case 's' -> new char[]{'s', 'z'};
            case 'z' -> new char[]{'z', 's'};
            default -> new char[]{firstLetter};
        };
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

    static PhoneticIndex readFrom(DataInput in, KeyArena tokenArena) throws IOException {
        return new PhoneticIndex(tokenArena, KeyArena.readFrom(in), OpenAddressingIntMap.readFrom(in),
                PhoneticPostings.readFrom(in));
    }
}
