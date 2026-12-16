package com.thanhdatpb.listingguard.trademark.index;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.CRC32C;

import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

/**
 * Immutable fuzzy trademark index with weekly delta overlay (ADR-095, Step 3).
 *
 * <p>Structure (in-memory-index-design.v1.md):
 * <ul>
 *   <li>KeyArena: all keys - single-token keys first (tokenIds {@code 0..numTokens-1}), then multi-token
 *       phrase keys, stored as UTF-8 in one byte array.</li>
 *   <li>OpenAddressingIntMap: exact key lookup (FNV-1a hash -> keyIds; collisions verified by arena bytes).</li>
 *   <li>CSRPostings: keyId -> sorted recordIds.</li>
 *   <li>SymmetricDeleteFuzzy: fuzzy token index over the single-token keys only, with real
 *       Damerau-Levenshtein verification.</li>
 *   <li>DeltaOverlay: weekly updates by import_id (fastutil maps + tombstones).</li>
 * </ul>
 *
 * <p>Immutable base + weekly delta overlay; queries are base + overlay - tombstones. Rebuild the base and
 * swap the snapshot off-peak after each weekly import. The snapshot file has a magic, a format version,
 * the data version (last import_id) and a CRC32C over the payload.
 */
public final class FuzzyTrademarkIndex {

    private static final int SNAPSHOT_MAGIC = 0x4C475449; // "LGTI"
    private static final int SNAPSHOT_FORMAT_VERSION = 4;

    private final KeyArena keyArena;
    private final OpenAddressingIntMap exactMap;      // key hash -> keyIds
    private final CSRPostings exactPostings;          // keyId -> recordIds (exact match)
    private final SymmetricDeleteFuzzy fuzzyIndex;    // fuzzy token index (token keys only)
    private final PhoneticIndex phoneticIndex;        // Double Metaphone key -> recordIds
    private final int numRecords;
    private final int numTokens;                      // keys 0..numTokens-1 are single tokens
    private final int numKeys;                        // tokens + phrase keys
    private final long importId;
    private final int version;

    public FuzzyTrademarkIndex(KeyArena keyArena, OpenAddressingIntMap exactMap,
                                CSRPostings exactPostings, SymmetricDeleteFuzzy fuzzyIndex,
                                int numRecords, int numTokens, long importId, int version) {
        this(keyArena, exactMap, exactPostings, fuzzyIndex, null, numRecords, numTokens, importId, version);
    }

    private FuzzyTrademarkIndex(KeyArena keyArena, OpenAddressingIntMap exactMap,
                                CSRPostings exactPostings, SymmetricDeleteFuzzy fuzzyIndex,
                                PhoneticIndex phoneticIndex, int numRecords, int numTokens,
                                long importId, int version) {
        this.keyArena = keyArena;
        this.exactMap = exactMap;
        this.exactPostings = exactPostings;
        this.fuzzyIndex = fuzzyIndex;
        this.phoneticIndex = phoneticIndex;
        this.numRecords = numRecords;
        this.numTokens = numTokens;
        this.numKeys = keyArena.size();
        this.importId = importId;
        this.version = version;
    }

    public KeyArena keyArena() { return keyArena; }
    public OpenAddressingIntMap exactMap() { return exactMap; }
    public CSRPostings exactPostings() { return exactPostings; }
    public SymmetricDeleteFuzzy fuzzyIndex() { return fuzzyIndex; }
    public boolean hasPhoneticIndex() { return phoneticIndex != null; }
    public int phoneticKeyCount() { return phoneticIndex == null ? 0 : phoneticIndex.keyCount(); }
    public int phoneticPostingCount() { return phoneticIndex == null ? 0 : phoneticIndex.totalPostings(); }
    public int numRecords() { return numRecords; }
    public int numTokens() { return numTokens; }
    public int numKeys() { return numKeys; }
    public long importId() { return importId; }
    public int version() { return version; }

    /**
     * Exact key lookup: the recordIds of every mark whose token or phrase key equals this key.
     * The query is lowercased first; keys are stored lowercase.
     */
    public int[] exactLookup(String key) {
        if (key == null || exactMap == null || keyArena == null || exactPostings == null) {
            return new int[0];
        }
        byte[] utf8 = key.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        int hash = OpenAddressingIntMap.fnv1a(utf8);
        for (int keyId : exactMap.getAllKeyIds(hash)) {
            if (keyArena.keyEquals(keyId, utf8)) {
                return exactPostings.getPostings(keyId);
            }
        }
        return new int[0];
    }

    /**
     * Fuzzy token lookup: the token keyIds within the length-adaptive Damerau-Levenshtein distance
     * (&le;4 exact, 5-8 d=1, &ge;9 d=2) of the query token.
     */
    public List<Integer> fuzzyTokenLookup(String token) {
        if (fuzzyIndex == null) {
            return Collections.emptyList();
        }
        return fuzzyIndex.fuzzyLookup(token);
    }

    /** Returns record ids whose mark token has a primary or alternate Double Metaphone key of the query. */
    public int[] phoneticLookup(String token) {
        return phoneticIndex == null ? new int[0] : phoneticIndex.lookup(token);
    }

    /**
     * Candidate generation for one listing token: exact records, verified symmetric-delete fuzzy
     * records, and phonetic-key records. SoundAlikeMatcher verifies the phonetic candidates later.
     */
    public int[] candidateRecordIds(String token) {
        return candidateRecordIds(token, null);
    }

    /** Candidate generation over base plus delta overlay, excluding tombstoned records. */
    public int[] candidateRecordIds(String token, DeltaOverlay delta) {
        return candidateRecordIds(token, delta, null, null, 0, Integer.MAX_VALUE, null);
    }

    /**
     * Candidate generation with a caller-owned listing query plan. The plan may precompute the
     * Double Metaphone keys once per listing token, skip phonetic lookup for common/short tokens,
     * and cap large phonetic posting lists. The no-options overload above remains recall-complete
     * for the golden retrieval gate.
     */
    int[] candidateRecordIds(String token, DeltaOverlay delta, String[] phoneticKeys,
                             CommonWordFilter commonWords, int minimumPhoneticLength,
                             int maxPhoneticPostings, CandidateStats stats) {
        IntOpenHashSet result = new IntOpenHashSet();
        int[] exact = exactLookup(token, delta);
        if (stats != null) {
            stats.tokens++;
            stats.exactCandidates += exact.length;
        }
        for (int recordId : exact) {
            result.add(recordId);
        }
        for (int tokenId : fuzzyTokenLookup(token, delta)) {
            int[] fuzzy = postingsFor(tokenId, delta);
            if (stats != null) {
                stats.fuzzyCandidates += fuzzy.length;
            }
            for (int recordId : fuzzy) {
                result.add(recordId);
            }
        }
        boolean skipPhonetic = exact.length > 0;
        if (skipPhonetic) {
            if (stats != null) stats.phoneticSkippedExact++;
        } else if (token == null || token.length() < minimumPhoneticLength) {
            skipPhonetic = true;
            if (stats != null) stats.phoneticSkippedShort++;
        } else if (commonWords != null && commonWords.isCommonWord(token)) {
            skipPhonetic = true;
            if (stats != null) stats.phoneticSkippedCommon++;
        }
        if (skipPhonetic || phoneticIndex == null) {
            return toSorted(result);
        }
        String[] keys = phoneticKeys == null ? PhoneticIndex.keysArray(token) : phoneticKeys;
        if (stats != null) stats.phoneticLookups++;
        for (int recordId : phoneticIndex.lookup(keys, token, maxPhoneticPostings, stats)) {
            result.add(recordId);
        }
        if (delta != null) {
            for (int recordId : delta.addedPhoneticRecordIds(token)) {
                if (!delta.isTombstoned(recordId)) {
                    result.add(recordId);
                }
            }
        }
        return toSorted(result);
    }

    /** Counters for one listing's candidate paths; intended for benchmark/evaluation evidence. */
    public static final class CandidateStats {
        long tokens;
        long exactCandidates;
        long fuzzyCandidates;
        long phoneticCandidates;
        long phoneticLookups;
        long phoneticKeysOverCap;
        long phoneticKeysDropped;
        long phoneticDirectVerifications;
        long phoneticSkippedExact;
        long phoneticSkippedShort;
        long phoneticSkippedCommon;

        public long tokens() { return tokens; }
        public long exactCandidates() { return exactCandidates; }
        public long fuzzyCandidates() { return fuzzyCandidates; }
        public long phoneticCandidates() { return phoneticCandidates; }
        public long phoneticLookups() { return phoneticLookups; }
        /** Number of sub-key rows that used direct verification because they exceeded the cap. */
        public long phoneticKeysOverCap() { return phoneticKeysOverCap; }
        /** Compatibility name for callers that reported capped rows before direct verification. */
        public long phoneticKeysCapped() { return phoneticKeysOverCap; }
        /** Number of sub-key rows dropped; this must remain zero for a lossless index. */
        public long phoneticKeysDropped() { return phoneticKeysDropped; }
        public long phoneticDirectVerifications() { return phoneticDirectVerifications; }
        public long phoneticSkippedExact() { return phoneticSkippedExact; }
        public long phoneticSkippedShort() { return phoneticSkippedShort; }
        public long phoneticSkippedCommon() { return phoneticSkippedCommon; }
    }

    /**
     * Exact key lookup over base + delta overlay - tombstones.
     */
    public int[] exactLookup(String key, DeltaOverlay delta) {
        int[] base = exactLookup(key);
        if (delta == null) {
            return base;
        }
        IntOpenHashSet result = new IntOpenHashSet();
        for (int recordId : base) {
            if (!delta.isTombstoned(recordId)) {
                result.add(recordId);
            }
        }
        for (int recordId : delta.addedRecordIds(key)) {
            if (!delta.isTombstoned(recordId)) {
                result.add(recordId);
            }
        }
        return toSorted(result);
    }

    /** Phonetic lookup over base + delta overlay - tombstones. */
    public int[] phoneticLookup(String token, DeltaOverlay delta) {
        IntOpenHashSet result = new IntOpenHashSet();
        for (int recordId : phoneticLookup(token)) {
            if (delta == null || !delta.isTombstoned(recordId)) {
                result.add(recordId);
            }
        }
        if (delta != null) {
            for (int recordId : delta.addedPhoneticRecordIds(token)) {
                if (!delta.isTombstoned(recordId)) {
                    result.add(recordId);
                }
            }
        }
        return toSorted(result);
    }

    /**
     * Fuzzy token lookup over base + delta overlay - tombstones. The overlay is small (one weekly
     * import), so its added tokens are scanned directly with the real Damerau-Levenshtein distance.
     * Overlay token ids continue after the base token ids ({@code numTokens + i}).
     */
    public List<Integer> fuzzyTokenLookup(String token, DeltaOverlay delta) {
        List<Integer> ids = new ArrayList<>(fuzzyTokenLookup(token));
        if (delta == null) {
            return ids;
        }
        String q = token == null ? "" : token.toLowerCase(Locale.ROOT);
        int maxDist = SymmetricDeleteFuzzy.maxDistanceForLength(q.length());
        List<String> added = delta.addedTokens();
        for (int i = 0; i < added.size(); i++) {
            if (SymmetricDeleteFuzzy.withinDistance(q, added.get(i), maxDist)) {
                ids.add(numTokens + i);
            }
        }
        Collections.sort(ids);
        return ids;
    }

    /**
     * The recordIds behind a token id from {@link #fuzzyTokenLookup(String, DeltaOverlay)}:
     * base postings for base token ids, overlay postings for overlay token ids, minus tombstones.
     */
    public int[] postingsFor(int tokenId, DeltaOverlay delta) {
        if (tokenId < numTokens) {
            int[] base = exactPostings.getPostings(tokenId);
            if (delta == null) {
                return base;
            }
            IntOpenHashSet result = new IntOpenHashSet();
            for (int recordId : base) {
                if (!delta.isTombstoned(recordId)) {
                    result.add(recordId);
                }
            }
            return toSorted(result);
        }
        if (delta == null) {
            return new int[0];
        }
        return delta.addedRecordIds(delta.addedTokens().get(tokenId - numTokens));
    }

    /**
     * The key text of a token id from {@link #fuzzyTokenLookup(String, DeltaOverlay)} (base arena or
     * overlay token).
     */
    public String tokenString(int tokenId, DeltaOverlay delta) {
        if (tokenId < numTokens) {
            return keyArena.getKey(tokenId);
        }
        if (delta == null) {
            throw new IndexOutOfBoundsException("token id " + tokenId + " is not in the base index");
        }
        return delta.addedTokens().get(tokenId - numTokens);
    }

    private static int[] toSorted(IntOpenHashSet set) {
        int[] result = set.toIntArray();
        Arrays.sort(result);
        return result;
    }

    /**
     * The index keys of one mark: a single-token mark is its token key; a multi-token mark is its
     * phrase key (the tokens joined by one space, the window form) plus every token key. The index
     * stays recall-complete; the phrase-only decision (weak-mark rule W1) belongs to the scoring step.
     */
    public static List<String> keysForMark(List<String> tokens) {
        if (tokens.isEmpty()) {
            return List.of();
        }
        if (tokens.size() == 1) {
            return List.of(tokens.get(0));
        }
        List<String> keys = new ArrayList<>(tokens.size() + 1);
        keys.add(String.join(" ", tokens));
        keys.addAll(tokens);
        return keys;
    }

    // Serialization ------------------------------------------------------------

    public void writeTo(DataOutput out) throws IOException {
        out.writeInt(version);
        out.writeLong(importId);
        out.writeInt(numRecords);
        out.writeInt(numTokens);
        out.writeInt(numKeys);
        keyArena.writeTo(out);
        exactMap.writeTo(out);
        exactPostings.writeTo(out);
        if (fuzzyIndex == null) {
            out.writeInt(-1);
        } else {
            out.writeInt(1);
            fuzzyIndex.writeTo(out);
        }
        if (phoneticIndex == null) {
            out.writeInt(-1);
        } else {
            out.writeInt(1);
            phoneticIndex.writeTo(out);
        }
    }

    public static FuzzyTrademarkIndex readFrom(DataInput in) throws IOException {
        int version = in.readInt();
        long importId = in.readLong();
        int numRecords = in.readInt();
        int numTokens = in.readInt();
        in.readInt(); // numKeys, kept for format compatibility; the arena carries it
        KeyArena keyArena = KeyArena.readFrom(in);
        OpenAddressingIntMap exactMap = OpenAddressingIntMap.readFrom(in);
        CSRPostings exactPostings = CSRPostings.readFrom(in);
        int fuzzyMarker = in.readInt();
        SymmetricDeleteFuzzy fuzzyIndex = fuzzyMarker >= 0 ? SymmetricDeleteFuzzy.readFrom(in, keyArena) : null;
        int phoneticMarker = in.readInt();
        PhoneticIndex phoneticIndex = phoneticMarker >= 0 ? PhoneticIndex.readFrom(in, keyArena) : null;
        return new FuzzyTrademarkIndex(keyArena, exactMap, exactPostings, fuzzyIndex, phoneticIndex,
                numRecords, numTokens, importId, version);
    }

    /**
     * Snapshot with magic, format version and CRC32C. Writes to a temp file, then renames atomically.
     */
    public void writeSnapshot(Path path) throws IOException {
        Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
        java.io.ByteArrayOutputStream payload = new java.io.ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payload)) {
            writeTo(out);
        }
        CRC32C crc = new CRC32C();
        byte[] bytes = payload.toByteArray();
        crc.update(bytes, 0, bytes.length);
        try (var out = Files.newOutputStream(tmp)) {
            var buffered = new BufferedOutputStream(out);
            try (DataOutputStream head = new DataOutputStream(buffered)) {
                head.writeInt(SNAPSHOT_MAGIC);
                head.writeInt(SNAPSHOT_FORMAT_VERSION);
                head.writeLong(crc.getValue());
                head.writeInt(bytes.length);
                head.write(bytes);
                head.flush();
            }
        }
        Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * Loads a snapshot written by {@link #writeSnapshot(Path)}; fails on a wrong magic, format version
     * or CRC32C.
     */
    public static FuzzyTrademarkIndex loadSnapshot(Path path) throws IOException {
        try (var in = Files.newInputStream(path)) {
            DataInputStream head = new DataInputStream(new BufferedInputStream(in));
            int magic = head.readInt();
            if (magic != SNAPSHOT_MAGIC) {
                throw new IOException("not a Listing Guard index snapshot: bad magic " + magic);
            }
            int formatVersion = head.readInt();
            if (formatVersion != SNAPSHOT_FORMAT_VERSION) {
                throw new IOException("index snapshot format version " + formatVersion
                        + " is not supported (expected " + SNAPSHOT_FORMAT_VERSION + ")");
            }
            long expectedCrc = head.readLong();
            int len = head.readInt();
            byte[] bytes = new byte[len];
            head.readFully(bytes);
            CRC32C crc = new CRC32C();
            crc.update(bytes, 0, len);
            if (crc.getValue() != expectedCrc) {
                throw new IOException("index snapshot CRC32C mismatch: file is corrupt");
            }
            return readFrom(new DataInputStream(new java.io.ByteArrayInputStream(bytes)));
        }
    }

    /**
     * Builder for constructing the index from keys and record postings.
     * Single-token keys ({@link #addToken(String)}) take part in exact and fuzzy lookup; phrase keys
     * ({@link #addPhraseKey(String)}) only in exact lookup, per the design (fuzzy is on tokens).
     */
    public static class Builder {
        private final Map<String, Integer> tokenToId = new HashMap<>();
        private final Map<String, Integer> phraseToId = new HashMap<>();
        private int[] postingKeys = new int[64];
        private int[] postingVals = new int[64];
        private int postingCount;
        private int numKeys;
        private final IntOpenHashSet records = new IntOpenHashSet();

        public Builder() {}

        /**
         * Adds a single-token key and returns its keyId (tokens come first in the arena).
         */
        public int addToken(String token) {
            String norm = token == null ? "" : token.toLowerCase(Locale.ROOT);
            Integer id = tokenToId.get(norm);
            if (id != null) return id;
            int newId = numKeys++;
            tokenToId.put(norm, newId);
            return newId;
        }

        /**
         * Adds a multi-token phrase key and returns its keyId (phrase keys follow the tokens).
         */
        public int addPhraseKey(String phraseKey) {
            String norm = phraseKey == null ? "" : phraseKey.toLowerCase(Locale.ROOT);
            Integer id = phraseToId.get(norm);
            if (id != null) return id;
            int newId = numKeys++;
            phraseToId.put(norm, newId);
            return newId;
        }

        /**
         * Links a keyId (token or phrase) to a recordId.
         */
        public void addPosting(int keyId, int recordId) {
            if (keyId < 0) {
                throw new IllegalArgumentException("negative keyId");
            }
            if (postingCount == postingKeys.length) {
                postingKeys = Arrays.copyOf(postingKeys, postingKeys.length * 2);
                postingVals = Arrays.copyOf(postingVals, postingVals.length * 2);
            }
            postingKeys[postingCount] = keyId;
            postingVals[postingCount] = recordId;
            postingCount++;
            records.add(recordId);
        }

        /**
         * Indexes one mark by its normalized tokens, using {@link #keysForMark(List)}.
         */
        public void addMark(int recordId, List<String> tokens) {
            for (String key : keysForMark(tokens)) {
                int keyId = key.indexOf(' ') < 0 ? addToken(key) : addPhraseKey(key);
                addPosting(keyId, recordId);
            }
        }

        public FuzzyTrademarkIndex build(long importId) {
            int numTokens = tokenToId.size();
            String[] keyByOldId = new String[numKeys];
            boolean[] tokenKey = new boolean[numKeys];
            for (Map.Entry<String, Integer> e : tokenToId.entrySet()) {
                keyByOldId[e.getValue()] = e.getKey();
                tokenKey[e.getValue()] = true;
            }
            for (Map.Entry<String, Integer> e : phraseToId.entrySet()) {
                keyByOldId[e.getValue()] = e.getKey();
            }

            // Renumber keys so the single-token keys occupy 0..numTokens-1. The fuzzy index only
            // sees that leading range; phrase keys follow it and stay exact-only. Without this,
            // addMark would interleave phrase ids with token ids and the fuzzy index would index
            // phrase keys while missing real tokens.
            int[] newId = new int[numKeys];
            int next = 0;
            for (int oldId = 0; oldId < numKeys; oldId++) {
                if (tokenKey[oldId]) {
                    newId[oldId] = next++;
                }
            }
            for (int oldId = 0; oldId < numKeys; oldId++) {
                if (!tokenKey[oldId]) {
                    newId[oldId] = next++;
                }
            }
            String[] idToKey = new String[numKeys];
            for (int oldId = 0; oldId < numKeys; oldId++) {
                idToKey[newId[oldId]] = keyByOldId[oldId];
            }

            KeyArena.Builder arenaBuilder = new KeyArena.Builder();
            for (String key : idToKey) {
                arenaBuilder.addKey(key);
            }
            KeyArena keyArena = arenaBuilder.build();

            OpenAddressingIntMap.Builder exactBuilder = new OpenAddressingIntMap.Builder(Math.max(1, numKeys));
            for (int keyId = 0; keyId < numKeys; keyId++) {
                exactBuilder.put(OpenAddressingIntMap.fnv1a(idToKey[keyId].getBytes(StandardCharsets.UTF_8)), keyId);
            }
            OpenAddressingIntMap exactMap = exactBuilder.build();

            CSRPostings.Builder csr = new CSRPostings.Builder(numKeys);
            for (int i = 0; i < postingCount; i++) {
                csr.add(newId[postingKeys[i]], postingVals[i]);
            }
            CSRPostings exactPostings = csr.build();

            SymmetricDeleteFuzzy fuzzyIndex = SymmetricDeleteFuzzy.build(keyArena, numTokens);
            PhoneticIndex phoneticIndex = PhoneticIndex.build(keyArena, numTokens, exactPostings);

            return new FuzzyTrademarkIndex(keyArena, exactMap, exactPostings, fuzzyIndex, phoneticIndex,
                    records.size(), numTokens, importId, 1);
        }
    }
}
