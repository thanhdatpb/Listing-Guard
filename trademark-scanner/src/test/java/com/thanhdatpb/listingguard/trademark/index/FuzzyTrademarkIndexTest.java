package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Unit tests for FuzzyTrademarkIndex and its Builder (the Builder.build() path is the real one:
 * arena + exact map + CSR postings + symmetric-delete fuzzy index).
 */
class FuzzyTrademarkIndexTest {

    private FuzzyTrademarkIndex.Builder builderWith(String... tokens) {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        for (String token : tokens) {
            builder.addToken(token);
        }
        return builder;
    }

    @Test
    void builder_build_exact_lookup() {
        FuzzyTrademarkIndex.Builder builder = builderWith("apple", "google", "microsoft");
        for (int i = 0; i < 3; i++) {
            builder.addPosting(i, 100 + i);
        }
        FuzzyTrademarkIndex index = builder.build(1);

        assertThat(index.exactLookup("apple")).containsExactly(100);
        assertThat(index.exactLookup("google")).containsExactly(101);
        assertThat(index.exactLookup("microsoft")).containsExactly(102);
        assertThat(index.numTokens()).isEqualTo(3);
        assertThat(index.numKeys()).isEqualTo(3);
        assertThat(index.numRecords()).isEqualTo(3);
    }

    @Test
    void builder_build_fuzzy_index_is_not_null_and_lookups_work() {
        FuzzyTrademarkIndex.Builder builder = builderWith("apple", "google", "microsoft");
        builder.addPosting(0, 10);
        FuzzyTrademarkIndex index = builder.build(1);

        assertThat(index.fuzzyIndex()).isNotNull();
        // "apple" is 5 letters -> d=1 budget, so "applx" (substitution) finds it
        assertThat(index.fuzzyTokenLookup("applx")).containsExactly(0);
        // 4-letter queries are exact-only
        assertThat(index.fuzzyTokenLookup("goog")).isEmpty();
    }

    @Test
    void phonetic_lookup_returns_records_for_primary_and_alternate_codes() {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(10, List.of("nike"));
        builder.addMark(11, List.of("phone"));
        FuzzyTrademarkIndex index = builder.build(1);

        assertThat(index.hasPhoneticIndex()).isTrue();
        assertThat(index.phoneticLookup("nyke")).contains(10);
        assertThat(index.candidateRecordIds("fone")).contains(11);
    }

    @Test
    void optimized_candidate_plan_skips_exact_short_and_common_phonetic_queries() {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(10, List.of("nike"));
        builder.addMark(11, List.of("air"));
        builder.addMark(12, List.of("blend"));
        FuzzyTrademarkIndex index = builder.build(1);
        CommonWordFilter commonWords = new CommonWordFilter(List.of("bland"));
        FuzzyTrademarkIndex.CandidateStats stats = new FuzzyTrademarkIndex.CandidateStats();

        assertThat(index.candidateRecordIds("nike", null, PhoneticIndex.keysArray("nike"), commonWords,
                4, 128, stats)).contains(10);
        assertThat(index.candidateRecordIds("aur", null, PhoneticIndex.keysArray("aur"), commonWords,
                4, 128, stats)).doesNotContain(11);
        assertThat(index.candidateRecordIds("bland", null, PhoneticIndex.keysArray("bland"), commonWords,
                4, 128, stats)).contains(12);

        assertThat(stats.phoneticSkippedExact()).isEqualTo(1);
        assertThat(stats.phoneticSkippedShort()).isEqualTo(1);
        assertThat(stats.phoneticSkippedCommon()).isEqualTo(1);
        assertThat(stats.phoneticLookups()).isEqualTo(0);
    }

    @Test
    void optimized_candidate_plan_verifies_large_phonetic_postings() {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(10, List.of("phone"));
        builder.addMark(11, List.of("phone"));
        FuzzyTrademarkIndex index = builder.build(1);
        FuzzyTrademarkIndex.CandidateStats stats = new FuzzyTrademarkIndex.CandidateStats();

        assertThat(index.candidateRecordIds("fone", null, PhoneticIndex.keysArray("fone"), null,
                4, 0, stats)).containsExactly(10, 11);
        assertThat(stats.phoneticKeysOverCap()).isGreaterThan(0);
        assertThat(stats.phoneticDirectVerifications()).isGreaterThanOrEqualTo(2);
        assertThat(stats.phoneticKeysDropped()).isZero();
        assertThat(stats.phoneticCandidates()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void builder_tokens_are_deduplicated_and_ids_reused() {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        int id1 = builder.addToken("apple");
        int id2 = builder.addToken("APPLE");
        assertThat(id2).isEqualTo(id1);

        builder.addPosting(id1, 42);
        FuzzyTrademarkIndex index = builder.build(1);

        assertThat(index.numTokens()).isEqualTo(1);
        assertThat(index.numKeys()).isEqualTo(1);
        assertThat(index.exactLookup("apple")).containsExactly(42);
    }

    @Test
    void builder_phrase_keys_are_exact_only() {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        int kestrel = builder.addToken("kestrel");
        int air = builder.addToken("air");
        int phrase = builder.addPhraseKey("kestrel air");
        builder.addPosting(kestrel, 7);
        builder.addPosting(air, 7);
        builder.addPosting(phrase, 7);
        FuzzyTrademarkIndex index = builder.build(1);

        assertThat(index.numTokens()).isEqualTo(2);
        assertThat(index.numKeys()).isEqualTo(3);
        assertThat(index.exactLookup("kestrel air")).containsExactly(7);
        // fuzzy lookup only covers the token keys
        assertThat(index.fuzzyTokenLookup("kestrel air")).isEmpty();
        assertThat(index.fuzzyTokenLookup("kestreel")).containsExactly(kestrel);
    }

    @Test
    void addMark_single_token_mark_indexes_token_key() {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(5, List.of("tundra"));
        FuzzyTrademarkIndex index = builder.build(1);

        assertThat(index.exactLookup("tundra")).containsExactly(5);
        assertThat(index.numRecords()).isEqualTo(1);
    }

    @Test
    void addMark_multi_token_mark_indexes_phrase_and_tokens() {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(9, List.of("kestrel", "air"));
        FuzzyTrademarkIndex index = builder.build(1);

        assertThat(index.exactLookup("kestrel air")).containsExactly(9);
        assertThat(index.exactLookup("kestrel")).containsExactly(9);
        assertThat(index.exactLookup("air")).containsExactly(9);
        assertThat(index.numTokens()).isEqualTo(2);
        assertThat(index.numKeys()).isEqualTo(3);
    }

    @Test
    void keysForMark_policy() {
        assertThat(FuzzyTrademarkIndex.keysForMark(List.of("tundra")))
                .containsExactly("tundra");
        assertThat(FuzzyTrademarkIndex.keysForMark(List.of("kestrel", "air")))
                .containsExactly("kestrel air", "kestrel", "air");
        assertThat(FuzzyTrademarkIndex.keysForMark(List.of())).isEmpty();
    }

    @Test
    void exact_lookup_missing_empty_and_null() {
        FuzzyTrademarkIndex index = builderWith("apple").build(1);

        assertThat(index.exactLookup("nonexistent")).isEmpty();
        assertThat(index.exactLookup("")).isEmpty();
        assertThat(index.exactLookup(null)).isEmpty();
    }

    @Test
    void fuzzy_lookup_null_and_empty() {
        FuzzyTrademarkIndex index = builderWith("apple").build(1);

        assertThat(index.fuzzyTokenLookup(null)).isEmpty();
        assertThat(index.fuzzyTokenLookup("")).isEmpty();
    }

    @Test
    void accessors() {
        FuzzyTrademarkIndex.Builder builder = builderWith("apple", "google");
        builder.addPosting(0, 1);
        builder.addPosting(1, 1);
        FuzzyTrademarkIndex index = builder.build(42);

        assertThat(index.importId()).isEqualTo(42);
        assertThat(index.version()).isEqualTo(1);
        assertThat(index.keyArena().size()).isEqualTo(2);
        assertThat(index.exactMap().size()).isEqualTo(2);
        assertThat(index.exactPostings().totalPostings()).isEqualTo(2);
        assertThat(index.numRecords()).isEqualTo(1); // the same record under two tokens
    }

    @Test
    void serialization_roundtrip_including_fuzzy() throws IOException {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(7, List.of("kestrel", "air"));
        builder.addMark(8, List.of("tundra"));
        FuzzyTrademarkIndex original = builder.build(3);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            original.writeTo(out);
        }

        FuzzyTrademarkIndex read;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            read = FuzzyTrademarkIndex.readFrom(in);
        }

        assertThat(read.importId()).isEqualTo(3);
        assertThat(read.numTokens()).isEqualTo(original.numTokens());
        assertThat(read.numKeys()).isEqualTo(original.numKeys());
        assertThat(read.numRecords()).isEqualTo(original.numRecords());
        assertThat(read.exactLookup("kestrel air")).containsExactly(7);
        assertThat(read.exactLookup("tundra")).containsExactly(8);
        // the fuzzy part survives the round trip
        assertThat(read.fuzzyIndex()).isNotNull();
        assertThat(read.fuzzyTokenLookup("tuntra")).isEqualTo(original.fuzzyTokenLookup("tuntra"));
        assertThat(read.fuzzyTokenLookup("tundra")).isEqualTo(original.fuzzyTokenLookup("tundra"));
    }
}
