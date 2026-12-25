package com.thanhdatpb.listingguard.api.app.settings;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.audit.QualityStore.Parts;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Which part the warning of "Chất lượng kiểm" names when more than half of the listings are "Cần sửa ngay" (ADR-137). */
class AdminQualityWarningTest {

    private static Parts parts(long judged, long trademarkFix, long rulesFix) {
        return new Parts(UUID.randomUUID(), judged, trademarkFix, 0, rulesFix, 0);
    }

    @Test
    void namesThePartThatHoldsMoreThanHalf() {
        assertThat(AdminQuality.warning(List.of(parts(10, 6, 1)))).isEqualTo("admin.quality.warning.trademark");
        assertThat(AdminQuality.warning(List.of(parts(10, 1, 6)))).isEqualTo("admin.quality.warning.rules");
        assertThat(AdminQuality.warning(List.of(parts(10, 6, 6)))).isEqualTo("admin.quality.warning.both");
        // each at half or less, over half only together
        assertThat(AdminQuality.warning(List.of(parts(10, 5, 4)))).isEqualTo("admin.quality.warning");
    }

    @Test
    void addsTheProjectsUp() {
        assertThat(AdminQuality.warning(List.of(parts(4, 4, 0), parts(6, 2, 0)))).isEqualTo("admin.quality.warning.trademark");
    }
}
