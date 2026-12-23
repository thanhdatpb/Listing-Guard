package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * The measurement of ADR-115: {@code trademark-risk-2026-12e} (before) against {@code trademark-risk-2026-12f} (after). The gate: "Cần sửa ngay" on the rows labelled
 * "Ổn" rises by at most two points in every set, text and register, and no level falls. The report goes to {@code target/famous-names-measure.md}.
 */
class FamousNameMeasureTest {

    private static final double MOST_POINTS = 2.0;

    @Test
    void measureAndHoldTheGate() throws IOException {
        LevelComparison comparison = new LevelComparison(PrintedTextTest.SHIPPED, FamousNameTest.SHIPPED);
        comparison.write(Path.of("target", "famous-names-measure.md"));

        assertThat(comparison.blocks()).allSatisfy(block -> {
            assertThat(block.risen(GoldenSets.OK, GoldenSets.NOW)).as(block.name()).isLessThanOrEqualTo(MOST_POINTS);
            assertThat(block.falls()).as(block.name()).isFalse();
        });
    }
}
