package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * FP-1 (ADR-088): a common word that names the listing's own product type. The catalog is invented: ordinary words
 * registered by nobody, with made-up classes. "shirt" and "mug" are both the word on the listing and the fictional
 * mark; "zorvex" is the invented brand that is not a common word.
 */
class ProductTypeWordTest {

    static final String SHIPPED = "rulesets/trademark-risk-2026-12c.yaml";
    private static final Set<String> WORDS = Set.of("shirt", "mug", "love", "mom", "meadow");
    private static final List<CatalogMark> MARKS = List.of(
            mark("shirt", 25), mark("mug", 21), mark("love", 25), mark("mom", 25),
            mark("meadow brook", 25), mark("zorvex", 25));

    private final TrademarkRuleset ruleset = withWords(SHIPPED, WORDS);
    private final TrademarkScanner scanner = scanner(ruleset);
    private final ListingClasses apparel = new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE);
    private final ListingClasses drinkware = new ListingClasses(List.of(21), ListingClasses.Source.PRODUCT_TYPE);

    private static CatalogMark mark(String name, Integer... classes) {
        return new CatalogMark(name, name, List.of(classes), null, false);
    }

    static TrademarkRuleset withWords(String ruleset, Set<String> words) {
        String text = TestRulesets.text(ruleset);
        String pinned = TrademarkRulesetLoader.parse(text).noise().listSha256();
        return TrademarkRulesetLoader.parse(text.replace(pinned, NoiseReduction.sha256Of(words))).withCommonWords(words);
    }

    private static TrademarkScanner scanner(TrademarkRuleset ruleset) {
        return new TrademarkScanner(ruleset, new InMemoryTrademarkCatalog("fictional-1", MARKS));
    }

    private static TrademarkCheckInput input(String title, String brand, String shop, String productType) {
        return new TrademarkCheckInput(title, List.of(), List.of(), null, brand, shop, null, null, productType);
    }

    private TrademarkFinding only(TrademarkCheckInput input, ListingClasses classes) {
        TrademarkResult result = scanner.scan(input, Watchlist.EMPTY, classes);
        assertThat(result.findings()).hasSize(1);
        return result.findings().get(0);
    }

    private static List<AdjustmentReason> reasons(TrademarkFinding finding) {
        return finding.evidence().riskAdjustments().stream().map(RiskAdjustment::reason).toList();
    }

    @Test
    void aCommonWordThatNamesTheProductTypeDropsToMediumWithItsOriginalLevel() {
        TrademarkFinding finding = only(input("shirt tee", null, null, null), apparel);

        assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(reasons(finding)).containsExactly(AdjustmentReason.PRODUCT_TYPE_WORD);
        assertThat(finding.evidence().riskAdjustments()).allSatisfy(adjustment -> assertThat(adjustment.from()).isEqualTo(RiskLevel.HIGH));
        assertThat(finding.message()).contains("mô tả đúng loại sản phẩm").contains("25");
    }

    @Test
    void aCommonWordOutsideTheProductTypeStillDropsToLow() {
        TrademarkFinding finding = only(input("shirt tee", null, null, null), drinkware);

        assertThat(finding.risk()).isEqualTo(RiskLevel.LOW);
        assertThat(reasons(finding)).containsExactly(AdjustmentReason.OUTSIDE_PRODUCT_CLASSES, AdjustmentReason.COMMON_WORD);
    }

    @Test
    void aWordInTheRightClassThatIsNotCommonStaysHigh() {
        TrademarkFinding finding = only(input("zorvex tee", null, null, null), apparel);

        assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(reasons(finding)).doesNotContain(AdjustmentReason.PRODUCT_TYPE_WORD);
    }

    @Test
    void aMultiWordLabelIsNeverLoweredAsAProductTypeWord() {
        TrademarkFinding finding = only(input("meadow brook tee", null, null, null), apparel);

        assertThat(finding.evidence().matchType()).isEqualTo(MatchType.PHRASE);
        assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(reasons(finding)).doesNotContain(AdjustmentReason.PRODUCT_TYPE_WORD);
    }

    @Test
    void aWatchedWordStaysHigh() {
        Watchlist watchlist = new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                List.of(new WatchlistEntry("e1", "Shirt", List.of(), List.of(25), null, null)));

        TrademarkResult result = scanner.scan(input("shirt tee", null, null, null), watchlist, apparel);

        assertThat(result.riskLevel()).isEqualTo(RiskLevel.HIGH);
        assertThat(result.findings()).allSatisfy(finding -> {
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
            assertThat(reasons(finding)).doesNotContain(AdjustmentReason.PRODUCT_TYPE_WORD);
        });
    }

    @Test
    void aWordUsedAsABrandIsNeverLowered() {
        TrademarkFinding asBrand = only(input(null, "shirt", null, null), apparel);
        assertThat(asBrand.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(asBrand.evidence().riskAdjustments()).isEmpty();

        // in the title too, once the brand or shop name holds the word (the brand field has its own finding)
        TrademarkFinding inTitle = scanner.scan(input("shirt tee", "Shirt Goods", null, null), Watchlist.EMPTY, apparel)
                .findings().stream().filter(finding -> finding.evidence().field().equals("title")).findFirst().orElseThrow();
        assertThat(inTitle.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(reasons(inTitle)).doesNotContain(AdjustmentReason.PRODUCT_TYPE_WORD);
    }

    @Test
    void noProductTypeMeansNoDowngrade() {
        assertThat(only(input("shirt tee", null, null, null), null).risk()).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    void thePreviousRulesetDoesNotHaveTheRule() {
        TrademarkRuleset old = withWords(NoiseReductionTest.SHIPPED, WORDS);
        TrademarkScanner oldScanner = scanner(old);

        TrademarkResult result = oldScanner.scan(input("shirt tee", null, null, null), Watchlist.EMPTY, apparel);

        assertThat(result.findings()).hasSize(1);
        assertThat(result.findings().get(0).risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(reasons(result.findings().get(0))).doesNotContain(AdjustmentReason.PRODUCT_TYPE_WORD);
    }
}
