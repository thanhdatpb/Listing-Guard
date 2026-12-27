package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** ADR-142: a famous name is "Cần sửa ngay" in the title, the tags and a printed text of ruleset 2026-12m, whatever its words and class. */
class TitlesAndLinesTest {

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12m.yaml");
    private static final TrademarkScanner SCANNER = TrademarkScanner.withoutCatalog(RULESET);

    private static List<TrademarkFinding> named(TrademarkResult result) {
        return result.findings().stream().filter(finding -> finding.ruleId().equals(RuleIds.FAMOUS_NAME)).toList();
    }

    private static List<TrademarkFinding> title(String title) {
        return named(SCANNER.scan(TrademarkCheckInput.ofTitle(title)));
    }

    private static List<TrademarkFinding> printed(String text) {
        return named(SCANNER.scanPrinted(TrademarkCheckInput.ofTitle(text), Watchlist.EMPTY));
    }

    private static RiskLevel highest(List<TrademarkFinding> findings) {
        return findings.stream().map(TrademarkFinding::risk).max(Enum::compareTo).orElse(null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Easter Bunny", "Mother Nature", "Mother Earth", "Queen of Hearts", "White Rabbit", "Big Brother", "Father Time"})
    void everydayFigures(String words) {
        assertThat(highest(title(words + " shirt"))).as(words).isEqualTo(RiskLevel.MEDIUM);
        assertThat(highest(printed(words))).isEqualTo(RiskLevel.MEDIUM);
        // ADR-144: everyday words beside another word are no finding of their own
        assertThat(highest(printed(words + " garden"))).isNull();
    }

    /** ADR-142: the classes of a catalog mark decided an everyday title until 2026-12m, which reads it from a list instead (ADR-144). */
    @Test
    void classesAreDistinctAndLimitedToPod() {
        var before = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12l.yaml");
        for (var classes : List.of(List.of(25), List.of(25, 35), List.of(25, 21), List.of(25, 21, 16))) {
            var mark = ScannerFixtures.mark(before, "Easter Bunny", classes, "sn-1");
            var scanner = ScannerFixtures.scannerOf(before, mark);
            var result = scanner.scan(TrademarkCheckInput.ofTitle("Easter Bunny shirt"));
            assertThat(result.riskLevel()).as(classes.toString()).isEqualTo(classes.contains(21) ? RiskLevel.HIGH : RiskLevel.MEDIUM);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Aaron Judge", "Mike Trout", "Josh Allen", "Ms Rachel", "Home Depot", "Dollar General", "Fireball Whisky",
            "Caterpillar Equipment", "Band-Aid", "FBI", "Formula 1", "Eras Tour", "Dungeons and Dragons video game", "Luigi"})
    void extraNames(String name) {
        assertThat(highest(title(name + " shirt"))).as(name).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    void ordinaryReadinessNeedsItsOwnCue() {
        assertThat(printed("I'm ready")).noneMatch(f -> f.message().contains("SpongeBob"));
        assertThat(printed("Bikini Bottom I'm ready")).anyMatch(f -> f.message().contains("SpongeBob") && f.risk() == RiskLevel.HIGH);
    }

    @Test
    void aLineNeedsEvidenceForTheHighestLevel() {
        assertThat(highest(printed("We were on a break"))).isEqualTo(RiskLevel.MEDIUM);
        assertThat(highest(printed("Friends We were on a break"))).isEqualTo(RiskLevel.HIGH);
        assertThat(printed("As you wish")).noneMatch(f -> f.message().contains("The Princess Bride"));
        assertThat(highest(title("Easter Bunny movie"))).isEqualTo(RiskLevel.HIGH);
        assertThat(printed("Chillin with my peeps")).noneMatch(f -> f.message().contains("Chilli"));
    }
}
