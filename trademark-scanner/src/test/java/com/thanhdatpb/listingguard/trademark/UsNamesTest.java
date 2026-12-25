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

/** ADR-135: college sports, US services, organisations and well-known people of the lists of ruleset 2026-12j. */
class UsNamesTest {

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12j.yaml");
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

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Michigan Wolverines Shirt; HIGH; Michigan Wolverines",
            "Georgia Bulldogs Mom Shirt; HIGH; Georgia Bulldogs",
            "Roll Tide Alabama Tee; HIGH; Roll Tide",
            "Proud Army Dad Shirt; MEDIUM; army dad",
            "Navy Moms Sweatshirt; MEDIUM; navy mom",
            "Girl Scout Cookie Dealer Shirt; HIGH; Girl Scout",
            "Cookie Dealer Tee; MEDIUM; Girl Scouts",
            "Chi Omega Sorority Sweatshirt; HIGH; Chi Omega",
            "Red Cross Volunteer Tee; HIGH; American Red Cross",
            "Tom Brady Jersey Shirt; HIGH; Tom Brady",
            "Dwayne Johnson Poster; HIGH; Dwayne Johnson",
            "Whitney Houston Vintage Tee; HIGH; Whitney Houston",
            "Drake Concert Shirt; MEDIUM; Drake",
            "Prince Tour Poster; MEDIUM; Prince"})
    void aNameOfTheListsIsReportedAtItsLevel(String title, RiskLevel risk, String name) {
        assertThat(title(title)).anySatisfy(finding -> {
            assertThat(finding.risk()).as(finding.message()).isEqualTo(risk);
            assertThat(finding.evidence().matchedMark()).containsIgnoringCase(name);
            assertThat(finding.message()).doesNotContain("{").contains("không phải");
        });
    }

    /** The words of a colour, a material, a craft, an animal or a phrase that only look like a name. */
    @ParameterizedTest
    @ValueSource(strings = {"Army Green Hoodie", "Navy Blue Shirt", "Air Dry Clay Ornament", "Bulldog Mom Shirt",
            "Save The Tigers Tee", "Red Cross Stitch Pattern", "Wolverine Animal Poster", "Drake Duck Decoy Sign", "Prince Charming Shirt",
            "Ice Cube Tray Mold", "Farmhouse Wall Art Farmer Gift", "St John Wall Art", "Dallas Long Sleeve Shirt", "Let It Go Yoga Shirt"})
    void wordsThatOnlyLookLikeANameAreLeftAlone(String title) {
        assertThat(title(title)).isEmpty();
    }

    /** The shoe of another list, never the service. */
    @Test
    void airForceOneIsNotTheService() {
        assertThat(title("Air Force 1 Shoe Charm")).noneSatisfy(finding -> assertThat(finding.evidence().matchedMark()).isEqualTo("Air Force"));
    }

    @Test
    void theCueOfACollegeMayStandOnTheDesign() {
        assertThat(printed("MICHIGAN FOOTBALL\nGO BLUE")).anySatisfy(finding -> {
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
            assertThat(finding.evidence().matchedMark()).isEqualTo("Michigan Wolverines");
        });
    }

    /** A sport beside a nickname that many schools have does not say which school: the finding asks to look. */
    @Test
    void aNicknameOfManySchoolsIsToLookAtBesideASport() {
        assertThat(title("Tigers Football Shirt")).singleElement().satisfies(finding -> {
            assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM);
            assertThat(finding.evidence().matchedMark()).contains(", ");
        });
    }

    @Test
    void theFullNameOfAPersonIsOfTheTitleTheTagsAndTheDesign() {
        TrademarkCheckInput described = new TrademarkCheckInput("Football Shirt", List.of(), List.of(), "A gift for a fan of Tom Brady", null, null, null, null);
        assertThat(named(SCANNER.scan(described))).singleElement().satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM));
        TrademarkCheckInput tagged = new TrademarkCheckInput("Football Shirt", List.of("serena williams"), List.of(), null, null, null, null, null);
        assertThat(named(SCANNER.scan(tagged))).singleElement().satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
        assertThat(printed("SERENA\nWILLIAMS")).singleElement().satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
    }

    @Test
    void aSongOfAFilmCountsBesideAWordOfTheFilm() {
        assertThat(title("Let It Go Elsa Shirt")).anySatisfy(finding -> assertThat(finding.evidence().matchedMark()).isEqualTo("Let It Go"));
    }
}
