package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** ADR-082 §1. The catalog is invented: ordinary words registered by nobody, with made-up classes. */
class NoiseReductionTest {

    static final String SHIPPED = "rulesets/trademark-risk-2026-12b.yaml";
    private static final Set<String> WORDS = Set.of("garden", "lantern", "meadow", "apple", "river", "silver");
    private static final List<CatalogMark> MARKS = List.of(
            mark("garden", 30), mark("meadow", 25, 41), mark("river"), mark("apple", 9), mark("lantern", 11),
            mark("silver meadow", 30), mark("zorvex", 30), mark("harborline", 30));

    private final TrademarkRuleset ruleset = withWords(WORDS);
    private final TrademarkScanner scanner = scanner(ruleset);
    private final ListingClasses apparel = new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE);

    private static CatalogMark mark(String name, Integer... classes) {
        return new CatalogMark(name, name, List.of(classes), null, false);
    }

    private static TrademarkRuleset withWords(Set<String> words) {
        String text = TestRulesets.text(SHIPPED);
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
    void aCommonWordOutsideTheListingsClassesIsLoweredToLowWithItsOriginalLevel() {
        TrademarkFinding finding = only(input("garden tee", null, null, null), apparel);

        assertThat(finding.risk()).isEqualTo(RiskLevel.LOW);
        assertThat(reasons(finding)).containsExactly(AdjustmentReason.OUTSIDE_PRODUCT_CLASSES, AdjustmentReason.COMMON_WORD);
        assertThat(finding.evidence().riskAdjustments()).allSatisfy(adjustment -> assertThat(adjustment.from()).isEqualTo(RiskLevel.HIGH));
        assertThat(finding.message()).contains("theo product type").contains("30").contains("25");
    }

    @Test
    void theSourceOfTheClassesIsSaid() {
        TrademarkFinding finding = only(input("garden tee", null, null, null),
                new ListingClasses(List.of(25), ListingClasses.Source.PROJECT_DEFAULT));

        assertThat(finding.message()).contains("theo mặc định của project");
    }

    @Test
    void aSharedClassNoClassesOrUndeterminedListingClassesKeepTheLevel() {
        assertThat(only(input("meadow tee", null, null, null), apparel).risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(only(input("river tee", null, null, null), apparel).risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(only(input("garden tee", null, null, null), null).risk()).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    void aWordUsedAsABrandIsNeverLowered() {
        for (TrademarkCheckInput asBrand : List.of(input(null, "garden", null, null), input(null, null, "garden", null))) {
            TrademarkFinding finding = only(asBrand, apparel);
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
            assertThat(finding.evidence().riskAdjustments()).isEmpty();
        }
        // in the title too, once the brand or shop name holds the word
        for (TrademarkCheckInput branded : List.of(input("garden tee", "Garden Goods", null, null),
                input("garden tee", null, "the garden shop", null))) {
            assertThat(scanner.scan(branded, Watchlist.EMPTY, apparel).findings())
                    .filteredOn(finding -> finding.evidence().field().equals("title"))
                    .singleElement().satisfies(finding -> {
                        assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM);
                        assertThat(reasons(finding)).containsExactly(AdjustmentReason.OUTSIDE_PRODUCT_CLASSES);
                    });
        }
    }

    @Test
    void aProtectedWordAnUnlistedWordAPhraseAndAFuzzyMatchAreNotCommonWords() {
        // apple is in the list and protected; zorvex is not in the list; silver meadow is two words
        for (String title : List.of("apple tee", "zorvex tee", "silver meadow tee")) {
            assertThat(scanner.scan(input(title, null, null, null), Watchlist.EMPTY, apparel).findings())
                    .allSatisfy(finding -> assertThat(reasons(finding)).doesNotContain(AdjustmentReason.COMMON_WORD));
        }
        // ADR-009's one level still applies to them outside the listing's classes
        assertThat(only(input("zorvex tee", null, null, null), apparel).risk()).isEqualTo(RiskLevel.MEDIUM);
        TrademarkFinding fuzzy = only(input("harborlin tee", null, null, null), apparel);
        assertThat(fuzzy.evidence().matchType()).isEqualTo(MatchType.FUZZY);
        assertThat(fuzzy.risk()).isEqualTo(RiskLevel.LOW);
        assertThat(reasons(fuzzy)).containsExactly(AdjustmentReason.OUTSIDE_PRODUCT_CLASSES);
    }

    @Test
    void aWatchedMarkStaysHighAndItsCatalogMatchIsNotLoweredAsACommonWord() {
        Watchlist watchlist = new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                List.of(new WatchlistEntry("e1", "Garden", List.of(), List.of(30), null, null)));

        TrademarkResult result = scanner.scan(input("garden tee", null, null, null), watchlist, apparel);

        assertThat(result.riskLevel()).isEqualTo(RiskLevel.HIGH);
        assertThat(result.findings()).allSatisfy(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
    }

    @Test
    void aRequestWithAProductTypeIsLoweredButNotInBrandOrShopName() {
        assertThat(only(input("garden tee", null, null, "apparel"), null).risk()).isEqualTo(RiskLevel.LOW);
        assertThat(only(input(null, "zorvex", null, "apparel"), null).risk()).isEqualTo(RiskLevel.HIGH);
        // the request's product type wins over classes of a listing
        assertThat(only(input("meadow tee", null, null, "apparel"),
                new ListingClasses(List.of(9), ListingClasses.Source.PROJECT_DEFAULT)).risk()).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    void withoutTheLoadedListNothingIsLoweredAsACommonWord() {
        TrademarkScanner unloaded = scanner(TrademarkRulesetLoader.loadClasspath(SHIPPED));

        assertThat(unloaded.scan(input("garden tee", null, null, null), Watchlist.EMPTY, apparel).findings())
                .singleElement().satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM));
    }

    @Test
    void anotherListIsRefused() {
        TrademarkRuleset shipped = TrademarkRulesetLoader.loadClasspath(SHIPPED);

        assertThatThrownBy(() -> shipped.withCommonWords(WORDS)).isInstanceOf(TrademarkRulesetException.class)
                .hasMessageContaining(shipped.noise().listSha256());
        assertThatThrownBy(() -> TestRulesets.shipped().withCommonWords(WORDS)).isInstanceOf(TrademarkRulesetException.class);
    }

    @Test
    void theServedRulesetIgnoresListingClasses() {
        TrademarkScanner served = scanner(TestRulesets.shipped());

        assertThat(served.scan(input("garden tee", null, null, null), Watchlist.EMPTY, apparel).findings())
                .singleElement().satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
        assertThat(ListingClasses.resolve(TestRulesets.shipped().noise(), "AMAZON", "SHIRT", Set.of(25))).isEmpty();
    }

    @Test
    void theClassesComeFromAMappedProductTypeThenTheProjectsDefault() {
        NoiseReduction noise = ruleset.noise();

        assertThat(ListingClasses.resolve(noise, "amazon", " shirt ", Set.of(16)))
                .contains(new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE));
        for (String unmapped : new String[] {null, "", "SOMETHING_ELSE"}) {
            assertThat(ListingClasses.resolve(noise, "AMAZON", unmapped, Set.of(21, 16)))
                    .contains(new ListingClasses(List.of(16, 21), ListingClasses.Source.PROJECT_DEFAULT));
            assertThat(ListingClasses.resolve(noise, "AMAZON", unmapped, Set.of())).isEqualTo(Optional.empty());
        }
        // the table is per marketplace
        assertThat(ListingClasses.resolve(noise, "ETSY", "SHIRT", Set.of())).isEmpty();
    }

    @Test
    void theNewRulesetIsThe11bOnePlusItsSection() {
        String old = TestRulesets.text(TestRulesets.SHIPPED).replace("\r\n", "\n");
        String added = TestRulesets.text(SHIPPED).replace("\r\n", "\n");

        assertThat(added.substring(added.indexOf("pack_id:"), added.indexOf("# Noise reduction (ADR-082")))
                .isEqualTo(old.substring(old.indexOf("pack_id:"), old.indexOf("# Source links:"))
                        .replace("version: trademark-risk-2026-11b\nchecked_at: 2026-11-11",
                                "version: trademark-risk-2026-12b\nchecked_at: 2026-12-03"));
        assertThat(added.substring(added.indexOf("# Source links:"))).isEqualTo(old.substring(old.indexOf("# Source links:")));
    }
}
