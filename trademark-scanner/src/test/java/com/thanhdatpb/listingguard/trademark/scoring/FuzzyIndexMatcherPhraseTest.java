package com.thanhdatpb.listingguard.trademark.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.TestRulesets;
import com.thanhdatpb.listingguard.trademark.index.FuzzyTrademarkIndex;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Phrase retrieval: the whole phrase is required, but each way of writing it around the index is found. */
class FuzzyIndexMatcherPhraseTest {

    private final TextNormalizer normalizer = new TextNormalizer(TestRulesets.shipped().normalization());
    private final FuzzyIndexMatcher matcher = matcher("Harry Potter", "Nike", "Zorvex Maison", "Kestrel");

    @Test
    void typoInOneWordOfAPhrase() {
        IndexedMatch match = only("Retro hoodie featuring Harrry Potter print", "Harry Potter");

        assertThat(match.score().matchType()).isIn(MatchType.FUZZY, MatchType.SOUND_ALIKE);
        assertThat(match.score().markSimilarity()).isBetween(Step5Scorer.FIX_NOW_MIN, 0.99);
        assertThat(match.start()).isEqualTo(3);
        assertThat(match.endExclusive()).isEqualTo(5);
    }

    @Test
    void typoInTheOtherWordOfAPhrase() {
        assertThat(marks("zorvex maisom poster")).containsExactly("Zorvex Maison");
    }

    @ParameterizedTest
    @ValueSource(strings = {"N I K E", "Bold N I K E artwork", "n.i.k.e hoodie", "n-i-k-e mug", "a n i k e"})
    void spacedLettersOfAOneWordMark(String listing) {
        assertThat(marks(listing)).containsExactly("Nike");
    }

    @Test
    void spacedLettersKeepTheSpanOfTheOriginalTokens() {
        IndexedMatch match = only("bold n i k e artwork", "Nike");

        assertThat(match.score().matchType()).isEqualTo(MatchType.EXACT);
        assertThat(match.start()).isEqualTo(1);
        assertThat(match.endExclusive()).isEqualTo(5);
    }

    @ParameterizedTest
    @ValueSource(strings = {"z o r v e x m a i s o n", "zorvexmaison tee", "z o r v e x maison", "zor vexmaison"})
    void spaceFreeFormsOfAPhrase(String listing) {
        assertThat(marks(listing)).containsExactly("Zorvex Maison");
    }

    @ParameterizedTest
    @ValueSource(strings = {"H4rry P0tter shirt", "Z0rvex Ma1son shirt"})
    void leetInAPhrase(String listing) {
        assertThat(marks(listing)).hasSize(1);
    }

    @Test
    void wordOrderIsTheLowerConfidenceMatch() {
        IndexedMatch match = only("maison zorvex tote", "Zorvex Maison");

        assertThat(match.score().matchType()).isEqualTo(MatchType.WORD_ORDER_VARIANT);
        assertThat(match.score().markSimilarity()).isEqualTo(MatchScore.WORD_ORDER_VARIANT);
    }

    @Test
    void wordOrderIsNotCombinedWithATypo() {
        assertThat(marks("maisom zorvex tote")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"harry", "potter mug", "harrry the gardener", "harry loves potter", "zorvex", "maison candle"})
    void aPartOfAPhraseNeverMatches(String listing) {
        assertThat(marks(listing)).isEmpty();
    }

    @Test
    void theWrittenPhraseStillScoresOne() {
        assertThat(only("harry potter mug", "Harry Potter").score().markSimilarity()).isEqualTo(1.0);
    }

    @Test
    void ordinarySingleLettersDoNotSpellAMark() {
        assertThat(marks("size s m l available")).isEmpty();
    }

    @Test
    void aDisclaimedWordIsNotMatchedWithATypo() {
        FuzzyIndexMatcher disclaiming = build(List.of(new TrademarkRecord(1, "Zorvex Maison", "", "", List.of(), "",
                "", null, false, Set.of(1), null, null, null)));

        assertThat(disclaiming.find("zorvex maisom")).isEmpty();
        assertThat(disclaiming.find("zorvex maison")).hasSize(1);
    }

    private IndexedMatch only(String listing, String mark) {
        List<IndexedMatch> found = matcher.find(listing);
        assertThat(found).extracting(match -> match.record().mark()).containsExactly(mark);
        return found.get(0);
    }

    private List<String> marks(String listing) {
        return matcher.find(listing).stream().map(match -> match.record().mark()).toList();
    }

    private FuzzyIndexMatcher matcher(String... marks) {
        List<TrademarkRecord> records = new ArrayList<>();
        for (String mark : marks) {
            records.add(new TrademarkRecord(records.size() + 1, mark));
        }
        return build(records);
    }

    private FuzzyIndexMatcher build(List<TrademarkRecord> records) {
        TextNormalizer text = new TextNormalizer(TestRulesets.shipped().normalization());
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        records.forEach(record -> builder.addMark(record.recordId(), text.tokenTexts(record.mark())));
        return new FuzzyIndexMatcher(builder.build(1), records, text);
    }
}
