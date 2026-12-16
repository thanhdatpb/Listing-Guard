package com.thanhdatpb.listingguard.trademark.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class GoodsRelatednessTest {

    private final GoodsRelatedness relatedness = new GoodsRelatedness();

    @Test
    void r1_sameNiceClassIsOne() {
        GoodsRelatedness.Result result = relatedness.evaluate("tshirt", List.of(25), "", false);

        assertThat(result.rule()).isEqualTo(GoodsRelatedness.Rule.R1_SAME_CLASS);
        assertThat(result.value()).isEqualTo(1.0);
    }

    @Test
    void r2_goodsTextNamingTheProductIsOne() {
        GoodsRelatedness.Result result = relatedness.evaluate("tshirt", List.of(41), "printed graphic t-shirts", false);

        assertThat(result.rule()).isEqualTo(GoodsRelatedness.Rule.R2_GOODS_TEXT);
        assertThat(result.value()).isEqualTo(1.0);
    }

    @Test
    void r3_famousMarkIgnoresClass() {
        GoodsRelatedness.Result result = relatedness.evaluate("tshirt", List.of(3), "cosmetics", true);

        assertThat(result.rule()).isEqualTo(GoodsRelatedness.Rule.R3_FAMOUS_MARK);
        assertThat(result.value()).isEqualTo(1.0);
    }

    @Test
    void r4MerchGroupHasAtLeastTheHalfFloor() {
        GoodsRelatedness.Result result = relatedness.evaluate("tshirt", List.of(9), "software", false);

        assertThat(result.rule()).isEqualTo(GoodsRelatedness.Rule.R4_MERCH_GROUP);
        assertThat(result.value()).isEqualTo(0.5);
    }

    @Test
    void r5_class35FeaturingOurGoodsIs085() {
        GoodsRelatedness.Result result = relatedness.evaluate("tshirt", List.of(35),
                "retail store services featuring t-shirts", false);

        assertThat(result.rule()).isEqualTo(GoodsRelatedness.Rule.R5_CLASS_35_FEATURING);
        assertThat(result.value()).isEqualTo(0.85);
    }

    @Test
    void r6_outsideTheMatrixUsesTheDefault() {
        GoodsRelatedness.Result result = relatedness.evaluate("tshirt", List.of(1), "industrial chemicals", false);

        assertThat(result.rule()).isEqualTo(GoodsRelatedness.Rule.R6_DEFAULT);
        assertThat(result.value()).isEqualTo(0.15);
    }
}
