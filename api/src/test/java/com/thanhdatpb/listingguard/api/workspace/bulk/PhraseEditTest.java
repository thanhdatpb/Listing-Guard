package com.thanhdatpb.listingguard.api.workspace.bulk;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.bulk.PhraseEdit.Options;
import com.thanhdatpb.listingguard.api.workspace.bulk.PhraseEdit.Result;
import org.junit.jupiter.api.Test;

/** What replacing or removing a phrase does to one text (ADR-073 §6). Every text is invented. */
class PhraseEditTest {

    private static Result apply(String text, String find, String replacement, boolean wholeWord, boolean ignoreCase) {
        return PhraseEdit.apply(text, new Options(find, replacement, wholeWord, ignoreCase));
    }

    @Test
    void aWholeWordDoesNotMatchInsideAnotherWord() {
        Result result = apply("Zeta mug, Zetabrand mug, a zeta_1 tag and zeta.", "zeta", "plain", true, true);

        assertThat(result.text()).isEqualTo("plain mug, Zetabrand mug, a zeta_1 tag and plain.");
        assertThat(result.matches()).isEqualTo(2);
    }

    @Test
    void withoutWholeWordsEveryPlaceMatches() {
        assertThat(apply("Zeta mug and Zetabrand", "Zeta", "Plain", false, false).text()).isEqualTo("Plain mug and Plainbrand");
    }

    @Test
    void theCaseMattersOnlyWhenAskedAndFollowsUnicode() {
        assertThat(apply("ZETA zeta", "zeta", "x", true, false).text()).isEqualTo("ZETA x");
        assertThat(apply("ĐÈN đèn", "đèn", "x", true, true).text()).isEqualTo("x x");
    }

    @Test
    void aWholeWordTakesTheLettersOfOtherLanguagesAsLetters() {
        assertThat(apply("đèn đènng", "đèn", "x", true, true).text()).isEqualTo("x đènng");
    }

    @Test
    void aTextTypedWithCombiningMarksStillMatches() {
        String decomposed = java.text.Normalizer.normalize("café mug", java.text.Normalizer.Form.NFD);

        Result result = apply(decomposed, "café", "plain", true, true);

        assertThat(result.matches()).isEqualTo(1);
        assertThat(result.text()).isEqualTo("plain mug");
    }

    @Test
    void theReplacementIsPlainTextAndTheFindIsNoPattern() {
        assertThat(apply("a (b) c", "(b)", "$1\\n", false, false).text()).isEqualTo("a $1\\n c");
        assertThat(apply("a.b axb", "a.b", "z", false, false).text()).isEqualTo("z axb");
    }

    @Test
    void removingAPhraseLeavesNoDoubledSpaceSeparatorOrEmptyBrackets() {
        assertThat(apply("Plain Zeta mug", "Zeta", "", true, false).text()).isEqualTo("Plain mug");
        assertThat(apply("Zeta - plain mug", "Zeta", "", true, false).text()).isEqualTo("plain mug");
        assertThat(apply("plain mug | Zeta", "Zeta", "", true, false).text()).isEqualTo("plain mug");
        assertThat(apply("A mug Zeta, in blue", "Zeta", "", true, false).text()).isEqualTo("A mug, in blue");
        assertThat(apply("A mug (Zeta) in blue", "Zeta", "", true, false).text()).isEqualTo("A mug in blue");
        assertThat(apply("first line\nZeta second  line", "Zeta", "", true, false).text()).as("only what the removal leaves is tidied")
                .isEqualTo("first line\nsecond  line");
    }

    @Test
    void nothingToFindChangesNothing() {
        assertThat(apply("text", "other", "x", true, true).matches()).isZero();
        assertThat(apply("text", "  ", "x", true, true).text()).isEqualTo("text");
        assertThat(apply("", "x", "y", true, true).matches()).isZero();
        assertThat(apply(null, "x", "y", true, true).text()).isNull();
    }
}
