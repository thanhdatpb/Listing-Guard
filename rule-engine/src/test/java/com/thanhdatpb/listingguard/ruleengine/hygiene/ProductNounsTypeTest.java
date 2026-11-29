package com.thanhdatpb.listingguard.ruleengine.hygiene;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** How a product type is spelled before it is looked up (ADR-039): the last part of a path, upper case, other characters as one underscore, none at either end. */
class ProductNounsTypeTest {

    @Test
    void aTypeIsTheLastPartOfItsPathInUpperCaseWithOneUnderscoreForEachRunOfOtherCharacters() {
        assertThat(ProductNouns.normalizeType("Home > Kitchen > Coffee Mugs")).isEqualTo("COFFEE_MUGS");
        assertThat(ProductNouns.normalizeType("a/b/t-shirt (adult)")).isEqualTo("T_SHIRT_ADULT");
        assertThat(ProductNouns.normalizeType("MUG")).isEqualTo("MUG");
    }

    @Test
    void underscoresAtEitherEndAreCutWhateverTheirNumber() {
        assertThat(ProductNouns.normalizeType("  --Mug--  ")).isEqualTo("MUG");
        assertThat(ProductNouns.normalizeType("_".repeat(50_000) + "x" + "_".repeat(50_000))).isEqualTo("X");
        assertThat(ProductNouns.normalizeType("!!!")).isEmpty();
        assertThat(ProductNouns.normalizeType("")).isEmpty();
        assertThat(ProductNouns.normalizeType(null)).isEmpty();
    }
}
