package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** ADR-139: in ruleset 2026-12k words of goods, plain senses and historic names are information, and an estate name is "Nên xem" at most. */
class FewerFindingsTest {

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12k.yaml");
    /** Made-up registrations: each word as a mark of the class written behind it. */
    private static final TrademarkScanner SCANNER = ScannerFixtures.scannerOf(RULESET, Stream.of("Shell:9", "Snap:9", "Bumper:9", "Sherpa:25", "Canvas:16",
                    "Apple:25", "Target:25", "Coach:25", "Boss:25", "Delta:16", "Shakespeare:25", "Van Gogh:16", "Beethoven:25", "Everest:25", "Liberty:25")
            .map(mark -> ScannerFixtures.mark(RULESET, mark.split(":")[0], List.of(Integer.parseInt(mark.split(":")[1])), "sn-" + mark.split(":")[0]))
            .toArray(CatalogMark[]::new));

    private static List<TrademarkFinding> title(String title) {
        return SCANNER.scan(TrademarkCheckInput.ofTitle(title)).findings();
    }

    private static RiskLevel highest(List<TrademarkFinding> findings) {
        return findings.stream().map(TrademarkFinding::risk).max(Enum::compareTo).orElse(null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Hard Shell Phone Case", "Soft Shell Jacket", "Snap Button Phone Case", "Bumper Phone Case", "Sherpa Lined Hoodie",
            "Canvas Wall Art Print", "Shock-Absorbing TPU Shell With Raised Edges", "Apple Picking Shirt", "Apple Pie Tee", "Target Practice Shirt", "Sea Shell Necklace", "Soccer Coach Gift Shirt",
            "Boss Lady Shirt", "River Delta Poster"})
    void wordsOfGoodsAndPlainSensesAreInformation(String title) {
        assertThat(title(title)).as(title).isNotEmpty().allSatisfy(finding -> assertThat(finding.risk()).as(finding.message()).isEqualTo(RiskLevel.LOW));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Apple Shirt", "Coach Shirt", "Delta Shirt"})
    void theSameWordAloneKeepsItsLevel(String title) {
        assertThat(highest(title(title))).as(title).isGreaterThan(RiskLevel.LOW);
    }

    @ParameterizedTest
    @ValueSource(strings = {"William Shakespeare Shirt", "Vincent Van Gogh Poster", "Ludwig Van Beethoven Tee", "Beethoven Tee", "Mount Everest Hoodie",
            "Statue Of Liberty Tee"})
    void aWordOfAHistoricNameIsInformation(String title) {
        assertThat(title(title)).as(title).isNotEmpty().allSatisfy(finding -> assertThat(finding.risk()).as(finding.message()).isEqualTo(RiskLevel.LOW));
    }

    @Test
    void theSentenceNamesTheHistoricName() {
        assertThat(title("William Shakespeare Shirt")).anySatisfy(finding -> assertThat(finding.message()).contains("tên 'William Shakespeare'"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Albert Einstein Shirt", "Einstein Physics Tee", "Frida Kahlo Print", "Bob Ross Painting Shirt"})
    void aNameWithAnActiveEstateStaysToLookAt(String title) {
        assertThat(highest(title(title))).as(title).isEqualTo(RiskLevel.MEDIUM);
    }

    /** A catalog that counted almost no word cannot say which words are everyday ones: "mom" is not the series of that name. */
    @Test
    void aSmallCatalogDoesNotMakeAnEverydayWordAFamousName() {
        assertThat(title("I Love Mom Mug")).noneSatisfy(finding -> assertThat(finding.ruleId()).isEqualTo(RuleIds.FAMOUS_NAME));
    }

    @Test
    void inTheBrandTheWordsStandAsABrand() {
        TrademarkCheckInput branded = new TrademarkCheckInput("Cute Shirt", List.of(), List.of(), null, "Shakespeare", null, null, null, null);
        assertThat(highest(SCANNER.scan(branded).findings())).isGreaterThan(RiskLevel.LOW);
    }
}
