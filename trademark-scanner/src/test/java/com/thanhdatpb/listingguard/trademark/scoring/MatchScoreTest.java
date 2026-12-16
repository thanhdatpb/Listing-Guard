package com.thanhdatpb.listingguard.trademark.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.TestRulesets;
import com.thanhdatpb.listingguard.trademark.index.FuzzyTrademarkIndex;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import com.thanhdatpb.listingguard.trademark.match.SoundAlikeMatcher;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MatchScoreTest {

    private final SoundAlikeMatcher soundAlike = new SoundAlikeMatcher(CommonWordFilter.shipped());

    @Test
    void exactMatchIsOne() {
        MatchScore score = MatchScore.compareToken("nike", "nike", soundAlike).orElseThrow();

        assertThat(score.markSimilarity()).isEqualTo(1.0);
        assertThat(score.matchType()).isEqualTo(MatchType.EXACT);
    }

    @Test
    void pluralMatchIsPointNinetyFive() {
        MatchScore score = MatchScore.compareToken("shirts", "shirt", soundAlike).orElseThrow();

        assertThat(score.markSimilarity()).isEqualTo(0.95);
        assertThat(score.matchType()).isEqualTo(MatchType.PLURAL);
    }

    @Test
    void fuzzyMatchUsesDistance() {
        MatchScore score = MatchScore.compareToken("zorvex", "zorvexa", null).orElseThrow();

        assertThat(score.matchType()).isEqualTo(MatchType.FUZZY);
        assertThat(score.markSimilarity()).isEqualTo(6.0 / 7.0);
    }

    @Test
    void soundAlikeUsesTheFixedPointNineScore() {
        MatchScore score = MatchScore.compareToken("nyke", "nike", soundAlike).orElseThrow();

        assertThat(score.markSimilarity()).isEqualTo(0.9);
        assertThat(score.matchType()).isEqualTo(MatchType.SOUND_ALIKE);
    }

    @Test
    void wholePhraseAndWordOrderUsePhraseMatcher() {
        MatchScore phrase = MatchScore.comparePhrase(List.of("blue", "harbor", "tools"),
                List.of("blue", "harbor", "tools"), Set.of(), soundAlike).orElseThrow();
        MatchScore order = MatchScore.comparePhrase(List.of("harbor", "blue", "tools"),
                List.of("blue", "harbor", "tools"), Set.of(), soundAlike).orElseThrow();

        assertThat(phrase.matchType()).isEqualTo(MatchType.PHRASE);
        assertThat(phrase.markSimilarity()).isEqualTo(1.0);
        assertThat(order.matchType()).isEqualTo(MatchType.WORD_ORDER_VARIANT);
        assertThat(order.markSimilarity()).isLessThan(phrase.markSimilarity());
    }

    @Test
    void partialMultiWordTextDoesNotMatch() {
        var score = MatchScore.comparePhrase(List.of("love", "this", "shirt"),
                List.of("love", "your", "mother", "earth"), Set.of(), soundAlike);

        assertThat(score).isEmpty();
    }

    @Test
    void fuzzyIndexMatcherUsesOnlyIndexCandidatesAndRejectsPartialPhrases() {
        TextNormalizer normalizer = new TextNormalizer(TestRulesets.shipped().normalization());
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(1, normalizer.tokenTexts("Love Your Mother Earth"));
        builder.addMark(2, normalizer.tokenTexts("Nike"));
        FuzzyTrademarkIndex index = builder.build(1);
        FuzzyIndexMatcher matcher = new FuzzyIndexMatcher(index, List.of(
                new TrademarkRecord(1, "Love Your Mother Earth"), new TrademarkRecord(2, "Nike")), normalizer);

        assertThat(matcher.find("I love this shirt")).isEmpty();
        assertThat(matcher.find("Nyke shoes")).extracting(match -> match.record().recordId()).containsExactly(2);
    }
}
