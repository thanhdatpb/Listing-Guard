package com.thanhdatpb.listingguard.trademark.index;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

/**
 * Weekly delta overlay by import_id (in-memory-index-design.v1.md, ADR-095 Step 3): fastutil maps for
 * the added marks plus a tombstone set for the removed and replaced records. Queries combine
 * base + overlay - tombstones. Not thread-safe; the weekly import rebuilds it before the swap.
 */
public final class DeltaOverlay {

    private final long importId;
    private final IntOpenHashSet tombstones = new IntOpenHashSet();
    private final List<String> addedTokens = new ArrayList<>();
    private final Object2ObjectOpenHashMap<String, IntOpenHashSet> addedByKey =
            new Object2ObjectOpenHashMap<>();
    private final Object2ObjectOpenHashMap<String, IntOpenHashSet> addedByPhoneticKey =
            new Object2ObjectOpenHashMap<>();

    public DeltaOverlay(long importId) {
        this.importId = importId;
    }

    public long importId() { return importId; }

    /**
     * Adds (or re-adds) a mark: every key of the mark points at its record id. Single-token keys
     * are also appended to {@link #addedTokens()} once so fuzzy lookup can scan them.
     */
    public void addMark(int recordId, List<String> keys) {
        for (String key : keys) {
            String norm = key.toLowerCase(Locale.ROOT);
            if (norm.indexOf(' ') < 0 && !addedByKey.containsKey(norm)) {
                addedTokens.add(norm);
            }
            addedByKey.computeIfAbsent(norm, k -> new IntOpenHashSet()).add(recordId);
            if (norm.indexOf(' ') < 0) {
                for (String phoneticKey : PhoneticIndex.keys(norm)) {
                    addedByPhoneticKey.computeIfAbsent(phoneticKey, k -> new IntOpenHashSet()).add(recordId);
                }
            }
        }
    }

    /**
     * Adds a mark by its normalized tokens, using {@link FuzzyTrademarkIndex#keysForMark(List)} (same
     * key policy as the base index builder, so base and overlay lookups compose).
     */
    public void addMarkTokens(int recordId, List<String> tokens) {
        addMark(recordId, FuzzyTrademarkIndex.keysForMark(tokens));
    }

    /**
     * Removes a record (or the old version of a changed one) via a tombstone.
     */
    public void removeMark(int recordId) {
        tombstones.add(recordId);
    }

    /**
     * A changed mark is the old record tombstoned plus the new keys added under the new record id.
     */
    public void changeMark(int oldRecordId, int newRecordId, List<String> newTokens) {
        removeMark(oldRecordId);
        addMarkTokens(newRecordId, newTokens);
    }

    public boolean isTombstoned(int recordId) {
        return tombstones.contains(recordId);
    }

    public int tombstoneCount() {
        return tombstones.size();
    }

    /**
     * The recordIds added for this exact key (empty when the overlay does not add it).
     */
    public int[] addedRecordIds(String key) {
        IntOpenHashSet ids = addedByKey.get(key == null ? "" : key.toLowerCase(Locale.ROOT));
        return ids == null ? new int[0] : ids.toIntArray();
    }

    /** The record ids added under either Double Metaphone code of a single token. */
    public int[] addedPhoneticRecordIds(String token) {
        IntOpenHashSet ids = new IntOpenHashSet();
        for (String key : PhoneticIndex.keys(token)) {
            IntOpenHashSet records = addedByPhoneticKey.get(key);
            if (records != null) {
                ids.addAll(records);
            }
        }
        int[] result = ids.toIntArray();
        Arrays.sort(result);
        return result;
    }

    /**
     * The single-token keys added by this overlay, in first-seen order.
     */
    public List<String> addedTokens() {
        return addedTokens;
    }

    public int addedKeyCount() {
        return addedByKey.size();
    }
}
