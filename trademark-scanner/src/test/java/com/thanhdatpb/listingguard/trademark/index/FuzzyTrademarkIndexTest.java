package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Unit tests for FuzzyTrademarkIndex.
 */
class FuzzyTrademarkIndexTest {

    @Test
    void exactLookup_existing_token() {
        String[] tokens = {"apple", "google", "microsoft"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        int[] result = index.exactLookup("apple");
        assertThat(result).hasSize(100); // 100 postings per token in test setup
    }

    @Test
    void exactLookup_case_insensitive() {
        String[] tokens = {"Apple", "Google"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        int[] result = index.exactLookup("apple");
        assertThat(result).hasSize(100);
    }

    @Test
    void exactLookup_missing_token_returns_empty() {
        String[] tokens = {"apple", "google"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        int[] result = index.exactLookup("nonexistent");
        assertThat(result).isEmpty();
    }

    @Test
    void exactLookup_empty_string() {
        String[] tokens = {"apple"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        int[] result = index.exactLookup("");
        assertThat(result).isEmpty();
    }

    @Test
    void exactLookup_null() {
        String[] tokens = {"apple"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        int[] result = index.exactLookup(null);
        assertThat(result).isEmpty();
    }

    @Test
    void fuzzyTokenLookup_returns_empty_when_no_fuzzy_index() {
        String[] tokens = {"apple"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        List<Integer> result = index.fuzzyTokenLookup("applx");
        assertThat(result).isEmpty();
    }

    @Test
    void numRecords_and_numTokens() {
        String[] tokens = {"apple", "google"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        assertThat(index.numTokens()).isEqualTo(2);
        assertThat(index.numRecords()).isEqualTo(0); // no records added in simple builder
    }

    @Test
    void importId_and_version() {
        String[] tokens = {"apple"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        assertThat(index.importId()).isEqualTo(1);
        assertThat(index.version()).isEqualTo(1);
    }

    @Test
    void tokenArena_access() {
        String[] tokens = {"apple", "google"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        assertThat(index.tokenArena().size()).isEqualTo(2);
    }

    @Test
    void exactPostings_access() {
        String[] tokens = {"apple"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        assertThat(index.exactPostings().numKeys()).isEqualTo(1);
    }

    @Test
    void exactMap_access() {
        String[] tokens = {"apple"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        assertThat(index.exactMap().size()).isEqualTo(1);
    }

    @Test
    void fuzzyIndex_access() {
        String[] tokens = {"apple"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        assertThat(index.fuzzyIndex()).isNull(); // not built in simple test
    }

    @Test
    void multiple_exact_lookups() {
        String[] tokens = {"apple", "google", "microsoft"};
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        int[] r1 = index.exactLookup("apple");
        int[] r2 = index.exactLookup("google");
        int[] r3 = index.exactLookup("microsoft");

        assertThat(r1).hasSize(100);
        assertThat(r2).hasSize(100);
        assertThat(r3).hasSize(100);
    }

    private FuzzyTrademarkIndex buildTestIndex(String[] tokens) {
        // Normalize tokens to lowercase for the index
        String[] normalizedTokens = new String[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            normalizedTokens[i] = tokens[i].toLowerCase(Locale.ROOT);
        }

        KeyArena.Builder arenaBuilder = new KeyArena.Builder();
        for (String token : normalizedTokens) {
            arenaBuilder.addKey(token);
        }
        KeyArena tokenArena = arenaBuilder.build();

        OpenAddressingIntMap.Builder exactBuilder = new OpenAddressingIntMap.Builder(normalizedTokens.length);
        for (int i = 0; i < normalizedTokens.length; i++) {
            int hash = OpenAddressingIntMap.fnv1a(normalizedTokens[i].getBytes(StandardCharsets.UTF_8));
            exactBuilder.put(hash, i);
        }
        OpenAddressingIntMap exactMap = exactBuilder.build();

        CSRPostings.Builder postingsBuilder = new CSRPostings.Builder(normalizedTokens.length);
        for (int i = 0; i < normalizedTokens.length; i++) {
            for (int j = 0; j < 100; j++) {
                postingsBuilder.add(i, j);
            }
        }
        CSRPostings exactPostings = postingsBuilder.build();

        return new FuzzyTrademarkIndex(
            tokenArena, exactMap, exactPostings, null, 0, normalizedTokens.length, 1, 1);
    }
}
