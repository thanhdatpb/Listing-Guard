package com.thanhdatpb.listingguard.trademark.match;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Weak-mark rules W1 (whole phrase only) and W4 (a disclaimed part never counts), plus the separate,
 * lower-confidence word-order variant (ADR-095 Step 4).
 */
class PhraseMatcherTest {

    @Test
    void wholePhraseMatchesConsecutiveTokens() {
        PhraseMatcher.MarkPhrase mark = PhraseMatcher.MarkPhrase.of("orchid", "maison");
        PhraseMatcher.Match match = PhraseMatcher.find(
                List.of("vintage", "orchid", "maison", "jacket"), mark).orElseThrow();
        assertThat(match.type()).isEqualTo(PhraseMatcher.Type.WHOLE_PHRASE);
        assertThat(match.start()).isEqualTo(1);
        assertThat(match.endExclusive()).isEqualTo(3);
        assertThat(match.confidence()).isEqualTo(PhraseMatcher.WHOLE_PHRASE_CONFIDENCE);
    }

    @Test
    void aSingleWordOfAMultiWordMarkDoesNotMatch() {
        // W1: "love" alone does not match LOVE YOUR MOTHER EARTH
        PhraseMatcher.MarkPhrase mark = PhraseMatcher.MarkPhrase.of("love", "your", "mother", "earth");
        assertThat(PhraseMatcher.find(List.of("i", "love", "this", "shirt"), mark)).isEmpty();
    }

    @Test
    void anInsertedWordBreaksThePhrase() {
        PhraseMatcher.MarkPhrase mark = PhraseMatcher.MarkPhrase.of("kestrel", "air");
        assertThat(PhraseMatcher.find(List.of("kestrel", "gift", "air"), mark)).isEmpty();
        assertThat(PhraseMatcher.find(List.of("kestrel", "air"), mark)).isPresent();
    }

    @Test
    void wordOrderVariantIsASeparateLowerConfidenceType() {
        PhraseMatcher.MarkPhrase mark = PhraseMatcher.MarkPhrase.of("orchid", "maison");
        PhraseMatcher.Match match = PhraseMatcher.find(
                List.of("maison", "orchid", "mug"), mark).orElseThrow();
        assertThat(match.type()).isEqualTo(PhraseMatcher.Type.WORD_ORDER_VARIANT);
        assertThat(match.confidence()).isLessThan(PhraseMatcher.WHOLE_PHRASE_CONFIDENCE);
    }

    @Test
    void aDifferentTokenSetIsNotAWordOrderVariant() {
        PhraseMatcher.MarkPhrase mark = PhraseMatcher.MarkPhrase.of("orchid", "maison");
        assertThat(PhraseMatcher.find(List.of("orchid", "garden"), mark)).isEmpty();
        assertThat(PhraseMatcher.find(List.of("maison", "kestrel"), mark)).isEmpty();
    }

    @Test
    void aDisclaimedPartAloneNeverCounts() {
        // W4: a single-token mark "AIR" with AIR disclaimed is never a match
        PhraseMatcher.MarkPhrase air = PhraseMatcher.MarkPhrase.of("air").disclaim(0);
        assertThat(PhraseMatcher.find(List.of("air", "shirt"), air)).isEmpty();

        // and the disclaimed token of a phrase does not match on its own either
        PhraseMatcher.MarkPhrase kestrelAir = PhraseMatcher.MarkPhrase.of("kestrel", "air").disclaim(1);
        assertThat(PhraseMatcher.find(List.of("air", "shirt"), kestrelAir)).isEmpty();
    }

    @Test
    void aWholePhraseWithADisclaimedPartStillMatches() {
        PhraseMatcher.MarkPhrase mark = PhraseMatcher.MarkPhrase.of("kestrel", "air").disclaim(1);
        PhraseMatcher.Match match = PhraseMatcher.find(List.of("kestrel", "air"), mark).orElseThrow();
        assertThat(match.type()).isEqualTo(PhraseMatcher.Type.WHOLE_PHRASE);
    }

    @Test
    void aMarkWhoseTokensAreAllDisclaimedNeverMatches() {
        PhraseMatcher.MarkPhrase mark = PhraseMatcher.MarkPhrase.of("pure", "gold").disclaim(0, 1);
        assertThat(PhraseMatcher.find(List.of("pure", "gold"), mark)).isEmpty();
    }

    @Test
    void emptyInputsNeverMatch() {
        assertThat(PhraseMatcher.find(List.of(), PhraseMatcher.MarkPhrase.of("orchid"))).isEmpty();
        assertThat(PhraseMatcher.find(List.of("orchid"), new PhraseMatcher.MarkPhrase(List.of(), java.util.Set.of())))
                .isEmpty();
    }
}
