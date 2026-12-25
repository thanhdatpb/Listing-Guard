package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.OrdinaryWords;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The section {@code ordinary_words} (ADR-130). The catalog holds ordinary words and phrases as marks, as a register of a million
 * marks does; the invented names stand for brands.
 */
class OrdinaryWordsTest {

    static final String SHIPPED = "rulesets/trademark-risk-2026-12i.yaml";
    static final String BEFORE = "rulesets/trademark-risk-2026-12h.yaml";

    /** Shared with the listing's class (25) unless a mark says otherwise. */
    private static final List<CatalogMark> MARKS = List.of(mark("meadow"), mark("mama"), mark("mama bear"), mark("lantern", 30),
            mark("bpa free"), mark("relaxed fit"), mark("the classic"), mark("all day"), mark("sip sip hooray"),
            mark("here comes the sun"), mark("garden party", 30), mark("shell"), mark("target"), mark("coach"), mark("puma"), mark("nike"),
            mark("zorvex meadow"), mark("love"), mark("emma"), mark("20"), mark("dont"), mark("nba"), mark("eco"), mark("usa"),
            mark("washington"), mark("texas"));

    private final TrademarkRuleset ruleset = TrademarkRulesetLoader.loadClasspath(SHIPPED);
    private final TrademarkScanner scanner = scanner(ruleset);
    private final ListingClasses apparel = new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE);

    private static CatalogMark mark(String name, Integer... classes) {
        return new CatalogMark(name, name.toUpperCase(Locale.ROOT), classes.length == 0 ? List.of(25) : List.of(classes), null, false);
    }

    private static TrademarkScanner scanner(TrademarkRuleset ruleset) {
        return new TrademarkScanner(ruleset, new InMemoryTrademarkCatalog("fictional-1", MARKS));
    }

    private static TrademarkCheckInput title(String title) {
        return TrademarkCheckInput.ofTitle(title);
    }

    private static TrademarkCheckInput listing(List<String> bullets, String description, String brand) {
        return new TrademarkCheckInput(null, List.of(), bullets, description, brand, null, null, null, null);
    }

    private TrademarkFinding only(TrademarkCheckInput input) {
        List<TrademarkFinding> findings = scanner.scan(input, Watchlist.EMPTY, apparel).findings();
        assertThat(findings).as("%s", findings).hasSize(1);
        return findings.get(0);
    }

    private TrademarkFinding printed(String text) {
        List<TrademarkFinding> findings = scanner.scanPrinted(title(text), Watchlist.EMPTY).findings();
        assertThat(findings).as("%s", findings).hasSize(1);
        return findings.get(0);
    }

    private static List<AdjustmentReason> reasons(TrademarkFinding finding) {
        return finding.evidence().riskAdjustments().stream().map(RiskAdjustment::reason).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"meadow tee", "love tee", "emma tee", "20 tee", "don't tee", "eco tee", "usa tee", "washington tee", "texas tee"})
    void oneOrdinaryWordIsInformationAndSaysWhy(String title) {
        TrademarkFinding finding = only(title(title));

        assertThat(finding.risk()).isEqualTo(RiskLevel.LOW);
        assertThat(reasons(finding)).containsExactly(AdjustmentReason.ORDINARY_WORD);
        assertThat(finding.message()).contains("từ thường").contains("ghi nhận").doesNotContain("{");
    }

    @Test
    void oneOrdinaryWordIsInformationInEveryFieldAndOutsideTheClassesTheOtherReasonIsStillSaid() {
        for (TrademarkCheckInput input : List.of(listing(List.of("meadow"), null, null), listing(List.of(), "meadow", null),
                listing(List.of(), null, "Meadow Goods"))) {
            assertThat(only(input).risk()).isEqualTo(RiskLevel.LOW);
        }
        TrademarkFinding outside = only(title("lantern tee"));
        assertThat(outside.risk()).isEqualTo(RiskLevel.LOW);
        assertThat(reasons(outside)).containsExactly(AdjustmentReason.OUTSIDE_PRODUCT_CLASSES, AdjustmentReason.ORDINARY_WORD);
    }

    @Test
    void aPrintedTextOfOneOrdinaryWordIsWorthALookAndAWordInsideALongerTextIsNot() {
        TrademarkFinding alone = printed("Meadow!");
        assertThat(alone.risk()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(reasons(alone)).containsExactly(AdjustmentReason.ORDINARY_WORD);
        assertThat(alone.message()).contains("toàn bộ chữ in").contains("Nên xem").doesNotContain("{");

        assertThat(printed("meadow forever").risk()).isEqualTo(RiskLevel.LOW);
    }

    /** shell and target are protected words of the ruleset, coach and puma famous marks: all four are English words too. */
    @ParameterizedTest
    @ValueSource(strings = {"shell", "target", "coach", "puma"})
    void aWordThatIsAlsoABrandIsWorthALook(String word) {
        TrademarkFinding finding = only(title(word + " tee"));

        assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(reasons(finding)).containsExactly(AdjustmentReason.BRAND_WORD);
        assertThat(finding.message()).contains("Nên xem").contains("Cần sửa ngay").doesNotContain("{");
    }

    @Test
    void aBrandThatIsNoEnglishWordAndALeagueOfThreeLettersKeepTheirLevel() {
        for (String word : List.of("nike", "nba")) {
            TrademarkFinding finding = only(title(word + " tee"));
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
            assertThat(finding.evidence().riskAdjustments()).isEmpty();
        }
    }

    @Test
    void aPhraseOfTwoWordsThatSaySomethingWinsOverTheOneWordInsideIt() {
        TrademarkFinding finding = only(title("mama bear tee"));

        assertThat(finding.evidence().matchedMark()).isEqualTo("MAMA BEAR");
        assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(reasons(finding)).containsExactly(AdjustmentReason.ORDINARY_PHRASE);
        assertThat(finding.message()).contains("Nên xem").doesNotContain("{");
    }

    @ParameterizedTest
    @ValueSource(strings = {"BPA FREE", "RELAXED FIT", "THE CLASSIC", "ALL DAY"})
    void aPhraseThatSaysLittleIsInformation(String phrase) {
        TrademarkFinding finding = only(title(phrase));

        assertThat(finding.risk()).isEqualTo(RiskLevel.LOW);
        assertThat(reasons(finding)).containsExactly(AdjustmentReason.ORDINARY_PHRASE);
    }

    @ParameterizedTest
    @CsvSource({"sip sip hooray, MEDIUM", "here comes the sun, HIGH"})
    void fromFourWordsAPhraseKeepsTheHighestLevel(String phrase, RiskLevel level) {
        assertThat(only(title(phrase)).risk()).isEqualTo(level);
        assertThat(printed(phrase).risk()).isEqualTo(level);
    }

    @Test
    void aPhraseInTheBodyOrOutsideTheClassesIsInformation() {
        assertThat(only(listing(List.of("mama bear"), null, null)).risk()).isEqualTo(RiskLevel.LOW);
        assertThat(only(listing(List.of(), "here comes the sun", null)).risk()).isEqualTo(RiskLevel.LOW);
        TrademarkFinding outside = only(title("garden party"));
        assertThat(outside.risk()).isEqualTo(RiskLevel.LOW);
        assertThat(reasons(outside)).containsExactly(AdjustmentReason.OUTSIDE_PRODUCT_CLASSES, AdjustmentReason.ORDINARY_PHRASE);
        // nobody knows the classes: they count as shared
        assertThat(scanner.scan(title("garden party")).findings()).singleElement()
                .satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM));
    }

    @Test
    void aPhraseWithAWordThatIsNotOrdinaryKeepsItsLevel() {
        TrademarkFinding finding = only(title("zorvex meadow"));

        assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(finding.evidence().riskAdjustments()).isEmpty();
    }

    @Test
    void theWholeBrandOrShopNameKeepsItsLevelAndAPartOfItDoesNot() {
        TrademarkFinding whole = only(listing(List.of(), null, "Meadow"));
        assertThat(whole.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(whole.evidence().riskAdjustments()).isEmpty();

        assertThat(only(listing(List.of(), null, "Meadow Lane Studio")).risk()).isEqualTo(RiskLevel.LOW);
        assertThat(only(listing(List.of(), null, "Mama Bear Studio")).risk()).isEqualTo(RiskLevel.MEDIUM);
    }

    @Test
    void aMarkOnTheWatchlistIsNeverLowered() {
        Watchlist watchlist = new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                List.of(new WatchlistEntry("e1", "Meadow", List.of(), List.of(25), null, null)));

        assertThat(scanner.scan(title("meadow tee"), watchlist, apparel).findings()).singleElement()
                .satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
    }

    /** A form of ordinary words does not go to the similar search at all (ADR-131); a word that is not ordinary still finds the mark. */
    @Test
    void aFuzzyHitOnAMarkOfOrdinaryWordsIsInformation() {
        assertThat(scanner.scan(title("meadows"), Watchlist.EMPTY, apparel).findings()).isEmpty();

        TrademarkFinding finding = only(title("meadowz"));

        assertThat(finding.evidence().matchType()).isEqualTo(MatchType.FUZZY);
        assertThat(finding.risk()).isEqualTo(RiskLevel.LOW);
        assertThat(reasons(finding)).containsExactly(AdjustmentReason.ORDINARY_WORD);
    }

    @Test
    void aRulesetWithoutTheSectionKeepsItsLevels() {
        TrademarkRuleset before = TrademarkRulesetLoader.loadClasspath(BEFORE);

        assertThat(before.ordinaryWords().declared()).isFalse();
        assertThat(scanner(before).scan(title("meadow tee"), Watchlist.EMPTY, apparel).findings()).singleElement()
                .satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
    }

    @Test
    void theWordsOfTheShippedRuleset() {
        OrdinaryWords words = ruleset.ordinaryWords();

        for (String ordinary : List.of("the", "dont", "youre", "hoodie", "tee", "fleece", "roomy", "dishwasher", "bpa", "emma", "olivia",
                "20", "20oz", "11x14", "1990s", "a", "xy", "meadow", "retro", "christmas", "monday", "est")) {
            assertThat(words.isOrdinary(ordinary)).as(ordinary).isTrue();
        }
        for (String other : List.of("nike", "shell", "target", "barbie", "jordan", "zorvex", "nba", "nfl", "disney")) {
            assertThat(words.isOrdinary(other)).as(other).isFalse();
        }
        assertThat(words.isBrandWord("shell")).isTrue();
        assertThat(words.isBrandWord("nike")).isFalse();
        for (String empty : List.of("the", "dont", "tee", "relaxed", "20oz", "oz", "a")) {
            assertThat(words.carriesMeaning(empty)).as(empty).isFalse();
        }
        for (String meaning : List.of("meadow", "bear", "emma", "free")) {
            assertThat(words.carriesMeaning(meaning)).as(meaning).isTrue();
        }
    }

    @Test
    void aListThatIsNotTheOneTheRulesetNamesIsRefused() {
        String text = TestRulesets.text(SHIPPED);
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(text.replaceFirst("pod-goods-words\\.v1: [0-9a-f]{64}",
                "pod-goods-words.v1: " + "0".repeat(64))))
                .isInstanceOf(TrademarkRulesetException.class).hasMessageContaining("pod-goods-words.v1");
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(text.replace("function-words.v1: ", "function-words.v9: ")))
                .isInstanceOf(TrademarkRulesetException.class).hasMessageContaining("function-words.v9");
    }
}
