package com.thanhdatpb.listingguard.trademark.match;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * The sound-alike gate on the pairs of phonetic-matching.v1.md.
 *
 * <p>The three required hits and the two required misses run as their own tests; the wider design note
 * set and its known misses run next to them, so a regression names the pair in the report.
 */
class SoundAlikeMatcherTest {

    private static final CommonWordFilter WORDS = CommonWordFilter.shipped();
    private static final SoundAlikeMatcher MATCHER = new SoundAlikeMatcher(WORDS);

    @Test
    void nykeSoundsLikeNike() {
        assertThat(MATCHER.isSoundAlike("nyke", "nike")).isTrue();
    }

    @Test
    void koolSoundsLikeCool() {
        assertThat(MATCHER.isSoundAlike("kool", "cool")).isTrue();
    }

    @Test
    void foneSoundsLikePhone() {
        assertThat(MATCHER.isSoundAlike("fone", "phone")).isTrue();
    }

    @Test
    void blandDoesNotSoundLikeBlendBecauseItIsACommonWord() {
        assertThat(WORDS.isCommonWord("bland")).isTrue();
        assertThat(MATCHER.isSoundAlike("bland", "blend")).isFalse();
    }

    @Test
    void loveDoesNotSoundLikeLiveBecauseItIsACommonWord() {
        assertThat(WORDS.isCommonWord("love")).isTrue();
        assertThat(MATCHER.isSoundAlike("love", "live")).isFalse();
    }

    @Test
    void designNoteHits() {
        assertThat(MATCHER.isSoundAlike("adidaz", "adidas")).isTrue();
        assertThat(MATCHER.isSoundAlike("pepsy", "pepsi")).isTrue();
        assertThat(MATCHER.isSoundAlike("reebock", "reebok")).isTrue();
        assertThat(MATCHER.isSoundAlike("hermez", "hermes")).isTrue();
        assertThat(MATCHER.isSoundAlike("starbux", "starbucks")).isTrue();
    }

    @Test
    void designNoteKnownMisses() {
        // different Double Metaphone codes
        assertThat(MATCHER.isSoundAlike("mike", "nike")).isFalse();
        // same code, skeleton distance 3, above max(2, 4 / 3)
        assertThat(MATCHER.isSoundAlike("nook", "nike")).isFalse();
        // known miss of the design: DM codes KS and KX; the edit-distance path owns it
        assertThat(MATCHER.isSoundAlike("gucy", "gucci")).isFalse();
    }

    @Test
    void shortMarksAreNotSoundAlikeCandidates() {
        assertThat(MATCHER.isSoundAlike("addi", "adi")).isFalse();
        assertThat(MATCHER.isSoundAlike("addidas", "adi")).isFalse();
    }

    @Test
    void aShortTokenInsideALongerMarkCanSoundAlike() {
        // AIR as a mark is three letters: exact or leetspeak only
        assertThat(MATCHER.isSoundAlike("aur", "air")).isFalse();
        // the same token inside KESTREL AIR (10 letters, spaces excluded) is a sound-alike
        int kestrelAirLength = "kestrel".length() + "air".length();
        assertThat(MATCHER.isSoundAlike("aur", "air", kestrelAirLength)).isTrue();
        assertThat(MATCHER.isSoundAlike("ari", "air", kestrelAirLength)).isTrue();
    }

    @Test
    void nullAndEmptyTokensNeverMatch() {
        assertThat(MATCHER.isSoundAlike(null, "nike")).isFalse();
        assertThat(MATCHER.isSoundAlike("nyke", null)).isFalse();
        assertThat(MATCHER.isSoundAlike("", "nike")).isFalse();
    }

    @Test
    void skeletonReusesEnhancedNormalizerTr39AndLeetMap() {
        assertThat(SoundAlikeMatcher.skeleton("phone")).isEqualTo("phone");
        assertThat(SoundAlikeMatcher.skeleton("kick")).isEqualTo("kick");
        assertThat(SoundAlikeMatcher.skeleton("quiz")).isEqualTo("quiz");
        assertThat(SoundAlikeMatcher.skeleton("xbox")).isEqualTo("xbox");
        assertThat(SoundAlikeMatcher.skeleton("n1ke")).isEqualTo("nlke");
        // z -> s and v -> f are phonetic, not in the EnhancedNormalizer skeleton
        assertThat(SoundAlikeMatcher.skeleton("zebra")).isEqualTo("zebra");
        assertThat(SoundAlikeMatcher.skeleton("vexlor")).isEqualTo("vexlor");
    }
}
