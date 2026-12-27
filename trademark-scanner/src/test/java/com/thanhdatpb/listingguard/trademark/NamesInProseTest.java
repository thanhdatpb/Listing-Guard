package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** ADR-144: what ruleset 2026-12m reads by the place of the words: everyday titles, cues in sentences, punctuation. */
class NamesInProseTest {

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12m.yaml");
    private static final TrademarkScanner SCANNER = TrademarkScanner.withoutCatalog(RULESET);

    /** The names of the lists in one listing that hold it. */
    private static List<TrademarkFinding> held(String title, String description) {
        var input = new TrademarkCheckInput(title, List.of(), List.of(), description, "", null, "", null);
        return SCANNER.scan(input).findings().stream()
                .filter(finding -> finding.ruleId().equals(RuleIds.FAMOUS_NAME) && finding.risk() != RiskLevel.LOW).toList();
    }

    private static RiskLevel level(List<TrademarkFinding> findings) {
        return findings.stream().map(TrademarkFinding::risk).max(Enum::compareTo).orElse(RiskLevel.LOW);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Inside Out", "At Home", "Big Brother", "The Office", "Friends"})
    void everydayWordsAreNoNameInASentence(String words) {
        assertThat(held("Unisex Shirt", "Wear it with " + words.toLowerCase(Locale.ROOT) + " and jeans.")).as(words).isEmpty();
        assertThat(level(held(words + " Shirt", ""))).as(words).isEqualTo(RiskLevel.MEDIUM);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Breaking Bad", "Cookie Monster", "Ninja Turtles", "Beauty and the Beast"})
    void aTitleOfOrdinaryWordsStaysATitle(String name) {
        assertThat(level(held(name + " Shirt", ""))).as(name).isEqualTo(RiskLevel.HIGH);
        assertThat(level(held("Unisex Shirt", "A gift for anyone who loves " + name + "."))).as(name).isEqualTo(RiskLevel.MEDIUM);
    }

    @Test
    void aGeneralCueCountsOnlyNearTheNameInASentence() {
        String far = "Made for baseball season. The print is soft and the colors stay bright after many washes, so wear it to the office.";
        assertThat(held("Unisex Shirt", far)).isEmpty();
        assertThat(held("Unisex Shirt", "Our favorite season of the office ever.")).isNotEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"Spooky Tee, Cool Aunt|Tré Cool", "Pumpkin Spice, Girls Weekend|Spice Girls",
            "Halloween Party, City Skyline|Party City", "Vintage Tee, Game Day|The Game"})
    void noNameIsFixNowAcrossPunctuation(String title, String name) {
        assertThat(held(title, "")).filteredOn(finding -> finding.evidence().matchedMark().equals(name))
                .allMatch(finding -> finding.risk() == RiskLevel.MEDIUM);
    }

    @Test
    void aMisspelledNameIsStillFoundButNotInOrdinaryWords() {
        assertThat(held("Tylor Swift Shirt", "")).anyMatch(finding -> finding.evidence().matchedMark().equals("Taylor Swift"));
        assertThat(held("Micheal Jordan Shirt", "")).anyMatch(finding -> finding.evidence().matchedMark().equals("Michael Jordan"));
        assertThat(held("Red White and Blue Shirt", "")).noneMatch(finding -> finding.evidence().matchedMark().equals("Ed White"));
    }

    @Test
    void aLineEndOfAPrintIsNotPunctuation() {
        var print = SCANNER.scanPrinted(new TrademarkCheckInput("BARBIE\nDREAMHOUSE", List.of(), List.of(), "", "", null, "", null), Watchlist.EMPTY);
        assertThat(print.findings()).noneMatch(finding -> finding.evidence().riskAdjustments().stream()
                .anyMatch(adjustment -> adjustment.reason() == AdjustmentReason.ACROSS_PUNCTUATION));
    }

    @Test
    void anUnknownShopIsNoName() {
        assertThat(held("Unisex Shirt", "Pack it for a day at the beach.")).isEmpty();
    }
}
