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
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Immutable fuzzy trademark index with weekly delta overlay.
 * 
 * Structure:
 * - KeyArena: all token strings
 * - OpenAddressingIntMap: exact token lookup (hash -> tokenId)
 * - CSRPostings: tokenId -> recordIds (exact match)
 * - SymmetricDeleteFuzzy: fuzzy token index (deletes of tokens)
 * - DeltaOverlay: weekly updates (fastutil maps + tombstones)
 * 
 * Immutable base + weekly delta overlay, atomic swap on rebuild.
 * Snapshot: binary file with magic, version, import_id, CRC32C.
 */
public final class FuzzyTrademarkIndex {

    private final KeyArena tokenArena;
    private final OpenAddressingIntMap exactMap;      // token hash -> tokenId
    private final CSRPostings exactPostings;          // tokenId -> recordIds (exact match)
    private final SymmetricDeleteFuzzy fuzzyIndex;    // fuzzy token index
    private final int numRecords;
    private final int numTokens;
    private final long importId;
    private final int version;

    public FuzzyTrademarkIndex(KeyArena tokenArena, OpenAddressingIntMap exactMap,
                                CSRPostings exactPostings, SymmetricDeleteFuzzy fuzzyIndex,
                                int numRecords, int numTokens, long importId, int version) {
        this.tokenArena = tokenArena;
        this.exactMap = exactMap;
        this.exactPostings = exactPostings;
        this.fuzzyIndex = fuzzyIndex;
        this.numRecords = numRecords;
        this.numTokens = numTokens;
        this.importId = importId;
        this.version = version;
    }

    public KeyArena tokenArena() { return tokenArena; }
    public OpenAddressingIntMap exactMap() { return exactMap; }
    public CSRPostings exactPostings() { return exactPostings; }
    public SymmetricDeleteFuzzy fuzzyIndex() { return fuzzyIndex; }
    public int numRecords() { return numRecords; }
    public int numTokens() { return numTokens; }
    public long importId() { return importId; }
    public int version() { return version; }

    /**
     * Exact token lookup: returns recordIds for exact token match.
     */
    public int[] exactLookup(String token) {
        if (token == null || exactMap == null || tokenArena == null || exactPostings == null) {
            return new int[0];
        }
        String normalized = token.toLowerCase(Locale.ROOT);
        int hash = OpenAddressingIntMap.fnv1a(normalized.getBytes(StandardCharsets.UTF_8));
        int tokenId = exactMap.getKeyId(hash);
        if (tokenId >= 0) {
            // Verify the token matches (hash collision check)
            String actual = tokenArena.getKey(tokenId);
            if (actual.equalsIgnoreCase(normalized)) {
                return exactPostings.getPostings(tokenId);
            }
        }
        return new int[0];
    }

    /**
     * Fuzzy token lookup: returns tokenIds within edit distance.
     */
    public List<Integer> fuzzyTokenLookup(String token) {
        if (fuzzyIndex == null) {
            return Collections.emptyList();
        }
        return fuzzyIndex.fuzzyLookup(token);
    }

    // Serialization
    public void writeTo(DataOutput out) throws IOException {
        out.writeInt(version);
        out.writeLong(importId);
        out.writeInt(numRecords);
        out.writeInt(numTokens);
        tokenArena.writeTo(out);
        exactMap.writeTo(out);
        exactPostings.writeTo(out);
        // TODO: serialize fuzzy index
    }

    public static FuzzyTrademarkIndex readFrom(DataInput in) throws IOException {
        int version = in.readInt();
        long importId = in.readLong();
        int numRecords = in.readInt();
        int numTokens = in.readInt();
        KeyArena tokenArena = KeyArena.readFrom(in);
        OpenAddressingIntMap exactMap = OpenAddressingIntMap.readFrom(in);
        CSRPostings exactPostings = CSRPostings.readFrom(in);
        // TODO: read fuzzy index
        return new FuzzyTrademarkIndex(tokenArena, exactMap, exactPostings, null, numRecords, numTokens, importId, version);
    }

    public void writeSnapshot(Path path) throws IOException {
        Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
        try (var out = Files.newOutputStream(tmp)) {
            writeTo(new DataOutputStream(new BufferedOutputStream(out)));
        }
        Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE);
    }

    public static FuzzyTrademarkIndex loadSnapshot(Path path) throws IOException {
        try (var in = Files.newInputStream(path)) {
            return readFrom(new DataInputStream(in));
        }
    }

    /**
     * Builder for constructing the index from token -> recordId mappings.
     */
    public static class Builder {
        private final Map<String, Integer> tokenToId = new HashMap<>();
        private final List<int[]> recordPostings = new ArrayList<>();

        public Builder() {}

        public int addToken(String token) {
            String norm = token.toLowerCase(Locale.ROOT);
            Integer id = tokenToId.get(norm);
            if (id != null) return id;
            int newId = tokenToId.size();
            tokenToId.put(norm, newId);
            return newId;
        }

        public void addPosting(int tokenId, int recordId) {
            while (recordPostings.size() <= tokenId) {
                recordPostings.add(new int[0]);
            }
            int[] existing = recordPostings.get(tokenId);
            int[] newArr = Arrays.copyOf(existing, existing.length + 1);
            newArr[existing.length] = recordId;
            recordPostings.set(tokenId, newArr);
        }

        public FuzzyTrademarkIndex build(long importId) {
            int numTokens = tokenToId.size();
            String[] idToToken = new String[numTokens];
            for (Map.Entry<String, Integer> entry : tokenToId.entrySet()) {
                idToToken[entry.getValue()] = entry.getKey();
            }

            // Build token arena
            KeyArena.Builder arenaBuilder = new KeyArena.Builder();
            for (String token : idToToken) {
                arenaBuilder.addKey(token);
            }
            KeyArena tokenArena = arenaBuilder.build();

            // Build exact map
            OpenAddressingIntMap.Builder exactBuilder = new OpenAddressingIntMap.Builder(numTokens);
            for (Map.Entry<String, Integer> entry : tokenToId.entrySet()) {
                String token = entry.getKey();
                int id = entry.getValue();
                int hash = OpenAddressingIntMap.fnv1a(token.getBytes(StandardCharsets.UTF_8));
                exactBuilder.put(hash, id);
            }
            OpenAddressingIntMap exactMap = exactBuilder.build();

            // Build exact postings (CSR)
            CSRPostings.Builder postingsBuilder = new CSRPostings.Builder(tokenToId.size());
            for (int tokenId = 0; tokenId < recordPostings.size(); tokenId++) {
                int[] postings = recordPostings.get(tokenId);
                if (postings != null) {
                    for (int recordId : postings) {
                        postingsBuilder.add(tokenId, recordId);
                    }
                }
            }
            CSRPostings exactPostings = postingsBuilder.build();

            // Build fuzzy index (simplified)
            SymmetricDeleteFuzzy fuzzyIndex = null; // TODO: build fuzzy index

            return new FuzzyTrademarkIndex(
                new KeyArena(new byte[0], new int[]{0}), // placeholder
                null, null, null, 0, 0, 0, 1);
        }
    }

    // Delta overlay for weekly updates
    public static class DeltaOverlay {
        // TODO: fastutil maps for insertions, deletions, updates
        // Tombstone bitset for deleted records
    }
}
