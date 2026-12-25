package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.catalog.CachedTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** ADR-131: which runs of words go to the similar search, what its answers are remembered by, and the misspelled brands. The invented names stand for brands. */
class SimilarSearchAndMisspellingsTest {

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath(OrdinaryWordsTest.SHIPPED);

    private final ListingClasses apparel = new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE);
    private final TrademarkScanner lists = TrademarkScanner.withoutCatalog(RULESET);

    private static CatalogMark mark(String name) {
        return new CatalogMark(name, name.toUpperCase(Locale.ROOT), List.of(25), null, false);
    }

    /** What the similar search was asked, as the database would be. */
    private static final class Asked implements TrademarkCatalog {
        private final TrademarkCatalog catalog;
        private final List<String> forms = new ArrayList<>();

        private Asked(String... marks) {
            this.catalog = new InMemoryTrademarkCatalog("fictional-1", Arrays.stream(marks).map(SimilarSearchAndMisspellingsTest::mark).toList());
        }

        @Override
        public String version() {
            return catalog.version();
        }

        @Override
        public Map<String, CatalogMark> findExact(Collection<String> normalizedForms) {
            return catalog.findExact(normalizedForms);
        }

        @Override
        public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> normalizedForms, double candidateThreshold) {
            forms.addAll(normalizedForms);
            return catalog.fuzzyCandidates(normalizedForms, candidateThreshold);
        }
    }

    @Test
    void onlyARunWithAWordOfFourLettersThatIsNotOrdinaryGoesToTheSimilarSearch() {
        Asked asked = new Asked("zorvex", "meadow");

        new TrademarkScanner(RULESET, asked).scan(TrademarkCheckInput.ofTitle("zorvexx garden hoodie qx 20oz"), Watchlist.EMPTY, apparel);

        assertThat(asked.forms).contains("zorvexx", "zorvexx garden", "zorvexx garden hoodie")
                .doesNotContain("garden", "garden hoodie", "hoodie", "hoodie qx", "garden hoodie qx");
    }

    @Test
    void aRunThatStandsInTheSellersOwnBrandIsNotCompared() {
        Asked asked = new Asked("zorvexa");
        TrademarkCheckInput input = new TrademarkCheckInput("Zorvexx Goods lanternix", List.of(), List.of(), null, "Zorvexx Goods", null, null, null, null);

        new TrademarkScanner(RULESET, asked).scan(input, Watchlist.EMPTY, apparel);

        assertThat(asked.forms).contains("lanternix", "goods lanternix", "zorvexx goods lanternix").doesNotContain("zorvexx", "zorvexx goods");
    }

    @Test
    void theAnswersOfTheSimilarSearchAreRememberedAndBounded() {
        Asked asked = new Asked("zorvexa", "zorvexb");
        CachedTrademarkCatalog cached = new CachedTrademarkCatalog(asked, 2);

        assertThat(cached.closest(List.of("zorvex", "lantern"), 0.3, 0.8)).containsOnlyKeys("zorvex")
                .extractingByKey("zorvex").satisfies(found -> assertThat(found.normalized()).isEqualTo("zorvexa"));
        assertThat(cached.closest(List.of("zorvex", "lantern"), 0.3, 0.8)).containsOnlyKeys("zorvex");
        assertThat(asked.forms).containsExactlyInAnyOrder("zorvex", "lantern");

        // a third form: the one asked for longest ago is forgotten and asked again
        cached.closest(List.of("meadowz"), 0.3, 0.8);
        asked.forms.clear();
        cached.closest(List.of("zorvex", "lantern"), 0.3, 0.8);
        assertThat(asked.forms).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Nkie hoodie|Nike", "Nik3 shirt|Nike", "N I K E tee|Nike", "N.I.K.E mug|Nike", "Vanz poster|Vans", "Appel mug|Apple",
            "Cocca-Cola poster|Coca-Cola", "Pumma hoodie|Puma", "Levi'Z mug|Levi's", "Adiddas tee|Adidas", "Adldas tee|Adidas", "Samsumg case|Samsung",
            "Rolexx poster|Rolex", "Ferrarri shirt|Ferrari", "Starbuckz tumbler|Starbucks", "Gucc1 tee|Gucci", "Star Warz tee|Star Wars",
            "Louis Vuiton bag|Louis Vuitton", "Hello Kity sticker|Hello Kitty"})
    void aMisspelledBrandNeedsWorkWhateverTheClass(String title, String brand) {
        List<TrademarkFinding> findings = lists.scan(TrademarkCheckInput.ofTitle(title), Watchlist.EMPTY, apparel).findings();

        assertThat(findings).as(title).filteredOn(finding -> finding.ruleId().equals(RuleIds.FAMOUS_NAME)
                && finding.evidence().matchedMark().equals(brand)).singleElement().satisfies(finding -> {
                    assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
                    assertThat(finding.message()).contains("viết gần giống").contains(brand).doesNotContain("{");
                    assertThat(finding.suggestion()).contains(brand).doesNotContain("{");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"Channel your inner calm", "Praga travel poster", "Prado museum print", "NBA fan tee", "NFL season mug", "Pheonix sunset tee",
            "Altas mountain print", "Tesla coil poster", "Nike shoes", "Vans road trip", "Nikes", "Apples and pears", "Supreme pizza shirt"})
    void anOrdinaryWordABrandAsWrittenAndATypoOfAnOrdinaryWordAreNoMisspelling(String title) {
        assertThat(lists.scan(TrademarkCheckInput.ofTitle(title), Watchlist.EMPTY, apparel).findings())
                .as(title).noneMatch(finding -> finding.message().contains("viết gần giống"));
    }

    @Test
    void theRulesetBeforeFindsNoMisspelling() {
        TrademarkScanner before = TrademarkScanner.withoutCatalog(TrademarkRulesetLoader.loadClasspath(OrdinaryWordsTest.BEFORE));

        assertThat(before.scan(TrademarkCheckInput.ofTitle("Nik3 shirt"), Watchlist.EMPTY, apparel).findings())
                .noneMatch(finding -> finding.message().contains("viết gần giống"));
    }
}
