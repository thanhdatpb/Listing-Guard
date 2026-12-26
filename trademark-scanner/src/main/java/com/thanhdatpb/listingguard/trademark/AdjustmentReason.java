package com.thanhdatpb.listingguard.trademark;

import java.util.Arrays;

/**
 * Why a catalog finding carries a lower level than the one its rule assigns (ADR-009, "Product classes and generic
 * words"). The {@link #code()} is the stable wire form used in the API and in the database.
 */
public enum AdjustmentReason {

    /** The request named a product type, the mark has Nice classes and none of them is one of the product type's. */
    OUTSIDE_PRODUCT_CLASSES("outside_product_classes"),

    /** The mark is a word in the ruleset's {@code generic_words} and the match has no brand context. */
    COMMON_WORD("common_word"),

    /**
     * The mark is a common word that names the listing's own product type (FP-1, ADR-088): the word describes the goods
     * instead of standing as a brand, so a HIGH exact match of one word drops to MEDIUM ("Nên xem").
     */
    PRODUCT_TYPE_WORD("product_type_word"),

    /** The mark is one ordinary word, such as a word of English, a name or a number (ADR-130): it says nothing about a brand by itself. */
    ORDINARY_WORD("ordinary_word"),

    /** The mark is one word that is both an English word and a known brand (ADR-130): "Nên xem". */
    BRAND_WORD("brand_word"),

    /** The mark is a phrase of ordinary words (ADR-130): its level depends on where it stands and how many words say something. */
    ORDINARY_PHRASE("ordinary_phrase"),

    /**
     * The name stands beside a word of another sense of it (ADR-138), such as an animal or a train, or the words stand beside a word of goods or of their plain
     * sense (ADR-139): it says what the text is about, not the name.
     */
    OTHER_SENSE("other_sense"),

    /** The words are part of the full name of a person who died before 1930, of a place, or of a person whose estate still enforces the name (ADR-139). */
    HISTORIC_NAME("historic_name"),

    /** The words make the name only when punctuation between them is not read (ADR-144), as in "Tee, Cool Aunt": "Nên xem" at most. */
    ACROSS_PUNCTUATION("across_punctuation"),

    /**
     * The name says what the goods are made of, how they travel, where the shop is or what they fit (ADR-144), such as the maker of a blank shirt beside a
     * garment word: information in a description or a bullet point, "Nên xem" at most for a maker in a title or a tag and for a device a thing fits.
     */
    SUPPLY_NAME("supply_name"),

    CATALOG_WEAK_EXACT("catalog_weak_exact"),
    CATALOG_ORDINARY_EXACT("catalog_ordinary_exact"),

    /**
     * A language model read the sentence around the match and said the word probably describes the product instead of naming a
     * brand (ADR-036). Only ever added by {@link LlmJudgement}, which can lower a MEDIUM catalog finding to LOW and does nothing else.
     */
    LLM_DESCRIPTIVE("llm_descriptive");

    private final String code;

    AdjustmentReason(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static AdjustmentReason ofCode(String code) {
        return Arrays.stream(values()).filter(reason -> reason.code.equals(code)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown risk adjustment reason: " + code));
    }
}
