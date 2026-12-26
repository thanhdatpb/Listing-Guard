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

/** ADR-141: a famous name is "Cần sửa ngay" in the title, the tags and a printed text of ruleset 2026-12l, whatever its words and class. */
class NameVariantsTest {

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12l.yaml");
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
    @ValueSource(strings = {"TaylorSwift", "SuperBowl", "DallasCowboys", "CocaCola", "PinkFloyd", "SuperMario", "TomAndJerry",
            "WaffleHouse", "Mine Craft", "Sponge Bob", "Play Station", "Poke-mon", "Bat Man", "Rick & Morty", "Rick n Morty", "Rick + Morty"})
    void spellingKeepsTheName(String spelling) {
        assertThat(highest(title(spelling + " shirt"))).as(spelling).isEqualTo(RiskLevel.HIGH);
        assertThat(highest(printed("#" + spelling))).as(spelling).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    void evidenceKeepsTheOriginalTagAndTheCanonicalName() {
        var input = new TrademarkCheckInput("Shirt", List.of("TaylorSwift"), List.of(), null, null, null, null, null);
        assertThat(named(SCANNER.scan(input))).anySatisfy(f -> assertThat(f.message()).contains("TaylorSwift", "Taylor Swift"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"William", "Florida", "my space", "Channel"})
    void ordinaryWordsDoNotBecomeJoinedNames(String text) {
        assertThat(title(text)).noneMatch(f -> f.risk() == RiskLevel.HIGH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Paw Patroll", "Dallas Cowboyz", "Game of Throne", "Stranger Thing"})
    void variantsAreToReview(String text) {
        assertThat(highest(title(text))).as(title(text).toString()).isEqualTo(RiskLevel.MEDIUM);
    }
}
