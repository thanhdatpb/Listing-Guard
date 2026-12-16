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
    private final String[] tokenSkeletons;
    private final long[] tokenBigramMasks;
    private final OverflowSearchIndex[] overflowIndexes;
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
        this.tokenSkeletons = new String[tokenArena.size()];
        this.tokenBigramMasks = new long[tokenArena.size()];
        this.overflowIndexes = new OverflowSearchIndex[keyArena.size()];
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
        boolean queryIsCommon = DIRECT_MATCHER.isCommonWord(queryToken);
        long queryBigramMask = SoundAlikeMatcher.bigramMask(skeleton);
        IntOpenHashSet records = new IntOpenHashSet();
        for (String code : codes) {
            for (int length = Math.max(0, skeleton.length() - 1);
                    length <= skeleton.length() + 1; length++) {
                for (char firstLetter : firstLetterFamilies(skeleton.charAt(0))) {
                    lookupSubKey(subKey(code, length, firstLetter), queryToken,
                            skeleton, queryIsCommon, queryBigramMask, maxPostingCount, stats, records);
                }
            }
        }
        int[] result = records.toIntArray();
        Arrays.sort(result);
        return result;
    }

    private void lookupSubKey(String subKey, String queryToken, String querySkeleton,
                              boolean queryIsCommon, long queryBigramMask, int maxPostingCount,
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
            }
            int[] directPostingIndexes = directPostingIndexes(keyId, querySkeleton, start, end);
            if (directPostingIndexes == null) {
                directPostingIndexes = new int[rowLength];
                for (int i = 0; i < rowLength; i++) {
                    directPostingIndexes[i] = start + i;
                }
            }
            if (stats != null) {
                stats.phoneticDirectVerifications += directPostingIndexes.length;
            }
            for (int postingIndex : directPostingIndexes) {
                int tokenId = postings.tokenId(postingIndex);
                String markToken = tokenArena.getKey(tokenId);
                if (DIRECT_MATCHER.isSoundAlikeWithKnownMetaphone(queryToken, markToken, querySkeleton,
                        tokenSkeleton(tokenId), queryIsCommon, queryBigramMask, tokenBigramMask(tokenId))) {
                    records.add(postings.recordId(postingIndex));
                }
            }
        }
    }

    /** Returns a lossless plausible-posting subset, or null when the q-gram bound cannot prune. */
    private int[] directPostingIndexes(int keyId, String querySkeleton, int start, int end) {
        OverflowSearchIndex index = overflowIndexes[keyId];
        if (index == null) {
            synchronized (overflowIndexes) {
                index = overflowIndexes[keyId];
                if (index == null) {
                    index = OverflowSearchIndex.build(this, start, end);
                    overflowIndexes[keyId] = index;
                }
            }
        }
        return index.candidates(querySkeleton);
    }

    private String tokenSkeleton(int tokenId) {
        String skeleton = tokenSkeletons[tokenId];
        if (skeleton == null) {
            skeleton = EnhancedNormalizer.skeleton(tokenArena.getKey(tokenId));
            tokenSkeletons[tokenId] = skeleton;
        }
        return skeleton;
    }

    private long tokenBigramMask(int tokenId) {
        long mask = tokenBigramMasks[tokenId];
        if (mask == 0L) {
            mask = SoundAlikeMatcher.bigramMask(tokenSkeleton(tokenId));
            tokenBigramMasks[tokenId] = mask;
        }
        return mask;
    }

    private static final class OverflowSearchIndex {
        private final int maximumBudget;
        private final int maxDepth;
        private final int[] firstEdges;
        private final int[] terminalHeads;
        private final int[] edgeChildren;
        private final char[] edgeCharacters;
        private final int[] edgeNext;
        private final int[] terminalPostingIndexes;
        private final int[] terminalNext;
        private final int root;

        private OverflowSearchIndex(int maximumBudget, int maxDepth, int[] firstEdges,
                                    int[] terminalHeads, int[] edgeChildren, char[] edgeCharacters,
                                    int[] edgeNext, int[] terminalPostingIndexes, int[] terminalNext,
                                    int root) {
            this.maximumBudget = maximumBudget;
            this.maxDepth = maxDepth;
            this.firstEdges = firstEdges;
            this.terminalHeads = terminalHeads;
            this.edgeChildren = edgeChildren;
            this.edgeCharacters = edgeCharacters;
            this.edgeNext = edgeNext;
            this.terminalPostingIndexes = terminalPostingIndexes;
            this.terminalNext = terminalNext;
            this.root = root;
        }

        static OverflowSearchIndex build(PhoneticIndex owner, int start, int end) {
            int maximumBudget = 0;
            for (int postingIndex = start; postingIndex < end; postingIndex++) {
                int tokenId = owner.postings.tokenId(postingIndex);
                maximumBudget = Math.max(maximumBudget,
                        Math.max(2, owner.tokenArena.getKey(tokenId).length() / 3));
            }
            Builder builder = new Builder(end - start, maximumBudget);
            for (int postingIndex = start; postingIndex < end; postingIndex++) {
                int tokenId = owner.postings.tokenId(postingIndex);
                String skeleton = owner.tokenSkeleton(tokenId);
                builder.add(skeleton, postingIndex);
            }
            return builder.build();
        }

        int[] candidates(String querySkeleton) {
            IntOpenHashSet candidates = new IntOpenHashSet();
            int[][] rows = new int[maxDepth + 1][querySkeleton.length() + 1];
            int[] initial = rows[0];
            for (int i = 0; i < initial.length; i++) {
                initial[i] = i;
            }
            collect(root, 0, initial, querySkeleton, rows, candidates);
            return candidates.toIntArray();
        }

        private void collect(int node, int depth, int[] previous, String query, int[][] rows,
                             IntOpenHashSet candidates) {
            for (int edge = firstEdges[node]; edge >= 0; edge = edgeNext[edge]) {
                int child = edgeChildren[edge];
                int[] current = rows[depth + 1];
                current[0] = depth + 1;
                int rowMinimum = current[0];
                char character = edgeCharacters[edge];
                for (int j = 1; j < current.length; j++) {
                    int cost = character == query.charAt(j - 1) ? 0 : 1;
                    int value = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1),
                            previous[j - 1] + cost);
                    current[j] = value;
                    rowMinimum = Math.min(rowMinimum, value);
                }
                if (rowMinimum <= maximumBudget) {
                    if (current[query.length()] <= maximumBudget) {
                        for (int posting = terminalHeads[child]; posting >= 0; posting = terminalNext[posting]) {
                            candidates.add(terminalPostingIndexes[posting]);
                        }
                    }
                    if (depth + 1 < maxDepth) {
                        collect(child, depth + 1, current, query, rows, candidates);
                    }
                }
            }
        }

        private static final class Builder {
            private final int maximumBudget;
            private int maxDepth;
            private int[] firstEdges;
            private int[] terminalHeads;
            private int[] edgeChildren;
            private char[] edgeCharacters;
            private int[] edgeNext;
            private int[] terminalPostingIndexes;
            private int[] terminalNext;
            private int nodeCount;
            private int edgeCount;
            private int terminalCount;
            private int root = -1;

            Builder(int capacity, int maximumBudget) {
                this.maximumBudget = maximumBudget;
                int size = Math.max(1, capacity);
                this.firstEdges = new int[size];
                this.terminalHeads = new int[size];
                Arrays.fill(this.firstEdges, -1);
                Arrays.fill(this.terminalHeads, -1);
                this.edgeChildren = new int[size];
                this.edgeCharacters = new char[size];
                this.edgeNext = new int[size];
                this.terminalPostingIndexes = new int[size];
                this.terminalNext = new int[size];
            }

            void add(String skeleton, int postingIndex) {
                maxDepth = Math.max(maxDepth, skeleton.length());
                if (root < 0) {
                    root = addNode();
                }
                int current = root;
                for (int i = 0; i < skeleton.length(); i++) {
                    char character = skeleton.charAt(i);
                    int edge = firstEdges[current];
                    while (edge >= 0 && edgeCharacters[edge] != character) {
                        edge = edgeNext[edge];
                    }
                    if (edge < 0) {
                        int child = addNode();
                        edge = addEdge(current, character, child);
                    }
                    current = edgeChildren[edge];
                }
                addTerminal(current, postingIndex);
            }

            private int addNode() {
                if (nodeCount == firstEdges.length) {
                    int nextLength = firstEdges.length * 2;
                    firstEdges = Arrays.copyOf(firstEdges, nextLength);
                    terminalHeads = Arrays.copyOf(terminalHeads, nextLength);
                    Arrays.fill(firstEdges, nodeCount, nextLength, -1);
                    Arrays.fill(terminalHeads, nodeCount, nextLength, -1);
                }
                firstEdges[nodeCount] = -1;
                terminalHeads[nodeCount] = -1;
                return nodeCount++;
            }

            private int addEdge(int parent, char character, int child) {
                if (edgeCount == edgeChildren.length) {
                    int nextLength = edgeChildren.length * 2;
                    edgeChildren = Arrays.copyOf(edgeChildren, nextLength);
                    edgeCharacters = Arrays.copyOf(edgeCharacters, nextLength);
                    edgeNext = Arrays.copyOf(edgeNext, nextLength);
                }
                edgeChildren[edgeCount] = child;
                edgeCharacters[edgeCount] = character;
                edgeNext[edgeCount] = firstEdges[parent];
                firstEdges[parent] = edgeCount;
                return edgeCount++;
            }

            private void addTerminal(int node, int postingIndex) {
                if (terminalCount == terminalPostingIndexes.length) {
                    int nextLength = terminalPostingIndexes.length * 2;
                    terminalPostingIndexes = Arrays.copyOf(terminalPostingIndexes, nextLength);
                    terminalNext = Arrays.copyOf(terminalNext, nextLength);
                }
                terminalPostingIndexes[terminalCount] = postingIndex;
                terminalNext[terminalCount] = terminalHeads[node];
                terminalHeads[node] = terminalCount++;
            }

            OverflowSearchIndex build() {
                return new OverflowSearchIndex(maximumBudget,
                        maxDepth, Arrays.copyOf(firstEdges, nodeCount), Arrays.copyOf(terminalHeads, nodeCount),
                        Arrays.copyOf(edgeChildren, edgeCount), Arrays.copyOf(edgeCharacters, edgeCount),
                        Arrays.copyOf(edgeNext, edgeCount), Arrays.copyOf(terminalPostingIndexes, terminalCount),
                        Arrays.copyOf(terminalNext, terminalCount), root);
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
