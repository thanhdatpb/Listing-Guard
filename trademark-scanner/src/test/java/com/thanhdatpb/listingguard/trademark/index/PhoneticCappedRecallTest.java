package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Scale-sized regression for capped phonetic candidate retrieval. */
class PhoneticCappedRecallTest {

    @Test
    void capped_phonetic_lookup_retrieves_all_planted_sound_alikes() {
        int markCount = 300_000;
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        int extraToken = 0;
        for (int recordId = 0; recordId < markCount; recordId++) {
            int plantedIndex = PhoneticRecallFixtures.plantedIndexForId(recordId, markCount);
            if (plantedIndex >= 0) {
                builder.addMark(recordId, List.of(PhoneticRecallFixtures.MARKS[plantedIndex]));
            } else if (recordId % 20 == 0) {
                int width = 2 + (recordId / 20) % 5;
                List<String> tokens = new ArrayList<>(width);
                for (int i = 0; i < width; i++) {
                    tokens.add(PhoneticRecallFixtures.syntheticToken(markCount + extraToken++));
                }
                builder.addMark(recordId, tokens);
            } else {
                builder.addMark(recordId, List.of(PhoneticRecallFixtures.syntheticToken(recordId)));
            }
        }
        FuzzyTrademarkIndex index = builder.build(1);
        FuzzyTrademarkIndex.CandidateStats stats = new FuzzyTrademarkIndex.CandidateStats();

        for (int i = 0; i < PhoneticRecallFixtures.COUNT; i++) {
            int expectedRecordId = PhoneticRecallFixtures.plantedRecordId(i, markCount);
            int[] candidates = index.candidateRecordIds(
                    PhoneticRecallFixtures.QUERIES[i], null,
                    PhoneticIndex.keysArray(PhoneticRecallFixtures.QUERIES[i]), null,
                    4, 128, stats);
            assertThat(candidates)
                    .as("planted query %s", PhoneticRecallFixtures.QUERIES[i])
                    .contains(expectedRecordId);
        }

        assertThat(stats.tokens()).isEqualTo(PhoneticRecallFixtures.COUNT);
        assertThat(stats.phoneticLookups()).isEqualTo(PhoneticRecallFixtures.COUNT);
        assertThat(stats.phoneticCandidates()).isGreaterThan(0);
        assertThat(stats.phoneticKeysDropped()).isZero();
    }
}
