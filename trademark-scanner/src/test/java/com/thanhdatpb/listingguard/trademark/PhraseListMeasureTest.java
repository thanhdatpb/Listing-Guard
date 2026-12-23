package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * The measurement of ADR-122: {@code trademark-risk-2026-12f} (before) against {@code trademark-risk-2026-12g} (after), so the difference is the list of slogans,
 * product names, fan names and catchphrases. The gate, on the open sets with every register: no row labelled "Ổn" rises to "Cần sửa ngay", and at most two points of
 * them rise to "Nên xem". The held-out sets are measured and hold nothing back. No level falls anywhere. The report goes to {@code target/phrase-list-measure.md}.
 */
class PhraseListMeasureTest {

    private static final double MOST_POINTS_TO_REVIEW = 2.0;

    @Test
    void measureAndHoldTheGate() throws IOException {
        LevelComparison comparison = new LevelComparison(FamousNameTest.SHIPPED, PhraseListTest.SHIPPED);
        comparison.write(Path.of("target", "phrase-list-measure.md"));

        assertThat(comparison.blocks()).filteredOn(LevelComparison.Block::open).isNotEmpty().allSatisfy(block -> {
            assertThat(block.risen(GoldenSets.OK, GoldenSets.NOW)).as(block.name()).isZero();
            assertThat(block.risen(GoldenSets.OK, GoldenSets.WATCH)).as(block.name()).isLessThanOrEqualTo(MOST_POINTS_TO_REVIEW);
        });
        assertThat(comparison.blocks()).filteredOn(LevelComparison.Block::falls).extracting(LevelComparison.Block::name).isEmpty();
    }
}
