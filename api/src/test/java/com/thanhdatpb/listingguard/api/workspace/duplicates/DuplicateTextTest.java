package com.thanhdatpb.listingguard.api.workspace.duplicates;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class DuplicateTextTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void theParagraphIsTheTitleThenTheTagsThenTheTextOnThePictures() throws Exception {
        var fields = json.readTree("{\"title\":\"  Ruby   MUG \",\"tags\":[\"Red Cup\",\" \",\"gift\"],\"description\":\"never in it\",\"bullet_points\":[\"nor this\"]}");
        assertThat(DuplicateText.paragraph(fields, List.of("Words ON the\ndesign", "second picture")))
                .isEqualTo("ruby mug\nred cup gift\nwords on the design\nsecond picture");
    }

    @Test
    void onAmazonTheSearchTermsPlayTheTagsAndAListOrAStringAreTheSame() throws Exception {
        assertThat(DuplicateText.paragraph(json.readTree("{\"title\":\"A\",\"search_terms\":\"b c\"}"), List.of()))
                .isEqualTo(DuplicateText.paragraph(json.readTree("{\"title\":\"A\",\"search_terms\":[\"b\",\"c\"]}"), List.of()));
    }

    @Test
    void textIsNfcAndLowerCaseSoTheSameWordTypedTwoWaysIsOneHash() throws Exception {
        String composed = "Cà phê";
        String decomposed = "Cà phê";
        assertThat(DuplicateText.paragraph(json.readTree("{\"title\":\"" + composed + "\"}"), null))
                .isEqualTo(DuplicateText.paragraph(json.readTree("{\"title\":\"" + decomposed.replace("ê", "ê").replace("à", "à") + "\"}"), null));
        assertThat(DuplicateText.normalize("À")).isEqualTo("à");
    }

    @Test
    void whatTheModelCutsIsTheTextOfThePicturesNotTheTitle() throws Exception {
        String longText = "x".repeat(9_000);
        String paragraph = DuplicateText.paragraph(json.readTree("{\"title\":\"keep this\"}"), List.of(longText));
        assertThat(paragraph.codePointCount(0, paragraph.length())).isEqualTo(DuplicateText.MAX_CODE_POINTS);
        assertThat(paragraph).startsWith("keep this\nxxx");
    }

    @Test
    void noTextIsAnEmptyParagraphAndTheHashOfTheRecipeIsStable() throws Exception {
        assertThat(DuplicateText.paragraph(json.readTree("{\"title\":\"  \",\"tags\":[]}"), List.of(" "))).isEmpty();
        assertThat(DuplicateText.paragraph(null, null)).isEmpty();
        assertThat(DuplicateText.hash("")).isEqualTo(DuplicateText.EMPTY_HASH).hasSize(64);
        assertThat(DuplicateText.hash("a")).isNotEqualTo(DuplicateText.hash("b"));
        assertThat(DuplicateText.RECIPE).isEqualTo("dedup-text-1");
    }

    @Test
    void theVersionOfPgvectorDecidesHowAFilteredSearchGoesOn() {
        assertThat(DuplicateFinder.atLeast("0.8.0")).isTrue();
        assertThat(DuplicateFinder.atLeast("0.8.1")).isTrue();
        assertThat(DuplicateFinder.atLeast("0.10.0")).isTrue();
        assertThat(DuplicateFinder.atLeast("1.0.0")).isTrue();
        assertThat(DuplicateFinder.atLeast("0.7.4")).isFalse();
        assertThat(DuplicateFinder.atLeast("0.6.0")).isFalse();
        assertThat(DuplicateFinder.atLeast(null)).isFalse();
        assertThat(DuplicateFinder.atLeast("x")).isFalse();
    }
}
