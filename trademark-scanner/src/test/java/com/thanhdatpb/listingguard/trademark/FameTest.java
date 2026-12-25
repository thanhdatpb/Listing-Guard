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

/** ADR-138: a famous name is "Cần sửa ngay" in the title, the tags and a printed text of ruleset 2026-12k, whatever its words and class. */
class FameTest {

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12k.yaml");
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

    /** Names of ordinary words, names of one word that is no everyday word, and names of another class than the product. */
    @ParameterizedTest
    @ValueSource(strings = {"Star Wars Shirt", "Game Of Thrones Shirt", "Stranger Things Tee", "Coca-Cola Shirt", "Pink Floyd Shirt",
            "Led Zeppelin Shirt", "Taco Bell Tee", "Breaking Bad Shirt", "Trader Joe's Tote Bag", "M&M's Shirt", "Batman Shirt",
            "Superman Shirt", "Snoopy Tee", "Jeep Shirt", "Google Shirt", "Hulk Shirt", "Transformers Shirt", "Ford Shirt",
            "Elsa Shirt", "Moana Shirt", "Grinch Mug", "NFL Mug", "Samsung Mug", "Simone Biles Shirt", "Shohei Ohtani Tee", "Marvel Shirt",
            "Lakers Shirt", "Dodgers Tee"})
    void aFamousNameIsToFixNow(String title) {
        assertThat(title(title)).as(title).isNotEmpty().anySatisfy(finding -> {
            assertThat(finding.risk()).as(finding.message()).isEqualTo(RiskLevel.HIGH);
            assertThat(finding.message()).doesNotContain("{").contains("không phải");
        });
        assertThat(printed(title)).as("printed " + title).anySatisfy(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
    }

    @Test
    void aNameInTheTagsIsToFixNow() {
        TrademarkCheckInput tagged = new TrademarkCheckInput("Cute Shirt", List.of("stranger things"), List.of(), null, null, null, null, null);
        assertThat(highest(named(SCANNER.scan(tagged)))).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    void inAnotherFieldTheSameNameIsToLookAt() {
        TrademarkCheckInput described = new TrademarkCheckInput("Cute Shirt", List.of(), List.of(), "A gift for a Star Wars night", null, null, null, null);
        assertThat(highest(named(SCANNER.scan(described)))).isEqualTo(RiskLevel.MEDIUM);
    }

    /** An everyday word that is also a famous name: in the title it is to look at, and with a word of its field it is to fix. */
    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Target Shirt; MEDIUM", "Apple Shirt; MEDIUM", "Shell Shirt; MEDIUM", "Coach Shirt; MEDIUM", "Frozen Shirt; MEDIUM",
            "Wicked Shirt; MEDIUM", "Prince Shirt; MEDIUM", "Mario Shirt; MEDIUM", "Stitch Shirt; MEDIUM", "Frozen Elsa Shirt; HIGH",
            "Frozen Arendelle Tee; HIGH", "Mario Kart Luigi Shirt; HIGH", "Lilo And Stitch Ohana Tee; HIGH"})
    void anEverydayWordNeedsAWordOfItsField(String title, RiskLevel risk) {
        assertThat(highest(title(title))).as(title).isEqualTo(risk);
    }

    @Test
    void anEverydayWordInTheDescriptionIsNoName() {
        TrademarkCheckInput described = new TrademarkCheckInput("Cute Shirt", List.of(), List.of(), "A shell of a good target", null, null, null, null);
        assertThat(named(SCANNER.scan(described))).isEmpty();
    }

    /** A team nickname that is an ordinary word still needs a word of its team. */
    @Test
    void anOrdinaryNicknameOfATeamStillNeedsACue() {
        assertThat(title("Grizzly Bear Shirt")).isEmpty();
        assertThat(title("Hair Clippers Sticker")).isEmpty();
    }

    /** An animal, a place or a thing that has the name of a famous one. */
    @ParameterizedTest
    @ValueSource(strings = {"Puma Mountain Lion Shirt", "Jaguar Jungle Poster", "Mustang Horse Ranch Shirt", "Subway Train Poster",
            "Black Panther Jungle Poster", "Abba Father Shirt"})
    void besideAWordOfAnotherSenseTheNameIsToLookAtAtMost(String title) {
        assertThat(title(title)).as(title).isNotEmpty()
                .allSatisfy(finding -> assertThat(finding.risk()).as(finding.message()).isEqualTo(RiskLevel.MEDIUM));
    }

    /** "black cat" is a word of the ruleset's ordinary labels: a cat mug is not the character. */
    @Test
    void aCatMugIsNotTheCharacter() {
        assertThat(title("Black Cat Dad Mug")).noneSatisfy(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
    }

    @Test
    void theSentenceSaysTheKindOfName() {
        assertThat(title("Stranger Things Tee")).anySatisfy(finding -> assertThat(finding.message()).contains("phim truyền hình"));
        assertThat(title("Jeep Shirt")).anySatisfy(finding -> assertThat(finding.message()).contains("hãng xe"));
    }

    @Test
    void theSentenceNamesTheMarkOfTheCatalogOnlyWhenTheCatalogHasIt() {
        TrademarkScanner catalogued = ScannerFixtures.scannerOf(RULESET, ScannerFixtures.mark(RULESET, "Star Wars", List.of(25), "sn-1"));
        assertThat(named(catalogued.scan(TrademarkCheckInput.ofTitle("Star Wars Shirt")))).anySatisfy(finding ->
                assertThat(finding.message()).contains("Catalog tham chiếu cũng có nhãn hiệu 'Star Wars'"));
        assertThat(title("Star Wars Shirt")).allSatisfy(finding -> assertThat(finding.message()).doesNotContain("Catalog tham chiếu"));
    }
}
