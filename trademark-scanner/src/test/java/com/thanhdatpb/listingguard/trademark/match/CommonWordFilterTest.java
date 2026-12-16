package com.thanhdatpb.listingguard.trademark.match;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The SCOWL size-60 filter and its two supplements (common-word-filter.v1.md).
 */
class CommonWordFilterTest {

    private static final CommonWordFilter FILTER = CommonWordFilter.shipped();

    @Test
    void listIsSize60LowercaseAndCoveredByTheSupplements() {
        // the size-60 lower-case list has 77,095 entries; famous marks are removed and slang added
        assertThat(FILTER.size()).isGreaterThan(70_000);
    }

    @Test
    void ordinaryWordsAreRecognized() {
        for (String word : List.of("love", "live", "bland", "blend", "vibes", "mama")) {
            assertThat(FILTER.isCommonWord(word)).as(word).isTrue();
        }
    }

    @Test
    void famousMarksAreSubtractedEvenWhenScowlHasTheLowercaseWord() {
        for (String mark : List.of("nike", "pepsi", "gucci", "adidas", "reebok", "hermes", "starbucks",
                "dove", "shell", "coach", "target", "apple", "polo", "mustang")) {
            assertThat(FILTER.isCommonWord(mark)).as(mark).isFalse();
        }
    }

    @Test
    void weakMarkRulesCanStillSeeTheUnderlyingScowlWord() {
        for (String word : List.of("dove", "shell", "coach", "target", "apple", "polo", "mustang")) {
            assertThat(FILTER.isScowlWord(word)).as(word).isTrue();
            assertThat(FILTER.isCommonWord(word)).as(word).isFalse();
        }
        assertThat(FILTER.isScowlWord("everest")).isFalse();
    }

    @Test
    void slangIsAdded() {
        for (String word : List.of("bruh", "sus", "yall", "lowkey", "rizz")) {
            assertThat(FILTER.isCommonWord(word)).as(word).isTrue();
        }
    }

    @Test
    void nonWordsStayOut() {
        for (String word : List.of("nyke", "kool", "fone", "adidaz", "pepsy", "reebock", "hermez", "starbux",
                "gucy")) {
            assertThat(FILTER.isCommonWord(word)).as(word).isFalse();
        }
    }

    @Test
    void lookupIgnoresCase() {
        assertThat(FILTER.isCommonWord("Love")).isTrue();
        assertThat(FILTER.isCommonWord("BLAND")).isTrue();
        assertThat(FILTER.isCommonWord(null)).isFalse();
    }

    @Test
    void aCallerCanBuildASmallFilter() {
        CommonWordFilter small = new CommonWordFilter(List.of(" Love ", "", "move", "MOVE"));
        assertThat(small.size()).isEqualTo(2);
        assertThat(small.isCommonWord("love")).isTrue();
        assertThat(small.isCommonWord("move")).isTrue();
        assertThat(small.isCommonWord("nike")).isFalse();
    }
}
