package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A mark of four to eight words is found exactly, and is reported instead of the shorter marks inside it (ADR-114). Every name is invented. */
class LongMarkTest {

    private static final String EIGHT = "Tavro Belmin Oskar Quen Ludo Farrow Minta Hesk";

    private final TrademarkRuleset ruleset = TrademarkRulesetLoader.loadClasspath(PrintedTextTest.SHIPPED);

    private static CatalogMark mark(String name, Integer... classes) {
        return new CatalogMark(name.toLowerCase(Locale.ROOT), name, List.of(classes), null, false);
    }

    private static TrademarkScanner scanner(TrademarkRuleset ruleset, CatalogMark... marks) {
        return new TrademarkScanner(ruleset, new InMemoryTrademarkCatalog("fictional-1", List.of(marks)));
    }

    private static List<String> marks(TrademarkResult result) {
        return result.findings().stream().map(finding -> finding.evidence().matchedMark()).toList();
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 5, 6, 7, 8})
    void aMarkOfUpToEightWordsIsFoundInEveryField(int words) {
        String name = String.join(" ", List.of(EIGHT.split(" ")).subList(0, words));
        TrademarkScanner scanner = scanner(ruleset, mark(name));

        for (TrademarkCheckInput input : List.of(TrademarkCheckInput.ofTitle("A nice " + name + " mug"),
                new TrademarkCheckInput(null, List.of(), List.of("first", "with " + name.toUpperCase(Locale.ROOT)), null, null, null, null, null),
                new TrademarkCheckInput(null, List.of(), "printed: " + name + ".", null, null, null))) {
            assertThat(scanner.scan(input).findings()).singleElement().satisfies(finding -> {
                assertThat(finding.ruleId()).isEqualTo("catalog_phrase");
                assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
                assertThat(finding.evidence().matchedMark()).isEqualTo(name);
            });
        }
        assertThat(scanner(TrademarkRulesetLoader.loadClasspath(PrintedTextTest.BEFORE), mark(name)).scan(TrademarkCheckInput.ofTitle(name)).findings())
                .as("what 2026-12c misses").isEmpty();
    }

    @Test
    void aMarkOfNineWordsIsNotFound() {
        String nine = EIGHT + " Jorvik";
        assertThat(scanner(ruleset, mark(nine)).scan(TrademarkCheckInput.ofTitle(nine)).findings()).isEmpty();
    }

    @Test
    void nothingLongerThanThreeWordsIsComparedFuzzily() {
        List<String> asked = new ArrayList<>();
        InMemoryTrademarkCatalog marks = new InMemoryTrademarkCatalog("fictional-1", List.of(mark(EIGHT)));
        TrademarkCatalog catalog = new TrademarkCatalog() {
            @Override
            public String version() {
                return marks.version();
            }

            @Override
            public Map<String, CatalogMark> findExact(Collection<String> forms) {
                return marks.findExact(forms);
            }

            @Override
            public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> forms, double threshold) {
                asked.addAll(forms);
                return marks.fuzzyCandidates(forms, threshold);
            }
        };
        TrademarkResult result = new TrademarkScanner(ruleset, catalog).scan(TrademarkCheckInput.ofTitle("Tavro Belmin Oskar Quen Ludo Farrow Minta Hesq"));

        assertThat(result.findings()).isEmpty();
        assertThat(asked).isNotEmpty().allSatisfy(form -> assertThat(form.split(" ").length).isLessThanOrEqualTo(3));
    }

    @Test
    void theLongMarkIsReportedInsteadOfTheShorterOnesInsideIt() {
        CatalogMark[] all = {mark("Tavro", 25), mark("Belmin Oskar", 25), mark("Tavro Belmin Oskar Quen", 25)};
        TrademarkCheckInput input = TrademarkCheckInput.ofTitle("Tavro Belmin Oskar Quen mug, Tavro");

        assertThat(marks(scanner(ruleset, all).scan(input))).containsExactly("Tavro Belmin Oskar Quen", "Tavro");
        assertThat(marks(scanner(TrademarkRulesetLoader.loadClasspath(PrintedTextTest.BEFORE), all).scan(input)))
                .as("2026-12c: the one-word mark wins").containsExactly("Tavro", "Belmin Oskar", "Tavro");
    }

    @Test
    void aShorterMarkOfHigherRiskStillWins() {
        TrademarkScanner scanner = scanner(ruleset, mark("Tavro", 25), mark("Tavro Belmin Oskar Quen", 9));
        TrademarkCheckInput input = TrademarkCheckInput.ofTitle("Tavro Belmin Oskar Quen");

        TrademarkResult result = scanner.scan(input, Watchlist.EMPTY, new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE));

        assertThat(result.findings()).first().satisfies(finding -> {
            assertThat(finding.evidence().matchedMark()).isEqualTo("Tavro");
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        });
        assertThat(result.riskLevel()).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    void theOlderRulesetsHaveNeitherKey() {
        for (String older : List.of(TestRulesets.SHIPPED, NoiseReductionTest.SHIPPED, PrintedTextTest.BEFORE)) {
            TrademarkRuleset.Matching matching = TrademarkRulesetLoader.loadClasspath(older).matching();
            assertThat(matching.maxExactTokens()).isEqualTo(matching.maxNgramTokens()).isEqualTo(3);
            assertThat(matching.preferLongerMark()).isFalse();
        }
        assertThat(ruleset.matching().maxNgramTokens()).isEqualTo(3);
        assertThat(ruleset.matching().maxExactTokens()).isEqualTo(8);
    }

    @Test
    void theExactLengthIsNeverBelowTheFuzzyOne() {
        String text = TestRulesets.text(PrintedTextTest.SHIPPED);
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(text.replace("max_exact_tokens: 8", "max_exact_tokens: 2")))
                .isInstanceOf(TrademarkRulesetException.class).hasMessageContaining("max_exact_tokens");
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(text.replace("prefer_longer_mark: true", "prefer_longer_mark: yes please")))
                .isInstanceOf(TrademarkRulesetException.class).hasMessageContaining("prefer_longer_mark");
    }

    /** 2026-12e is 2026-12c with the two keys and the section and nothing else: every key of 2026-12c has the same value. */
    @Test
    void nothingElseOfTheRulesetChanged() {
        TrademarkRuleset before = TrademarkRulesetLoader.loadClasspath(PrintedTextTest.BEFORE);

        assertThat(ruleset).usingRecursiveComparison()
                .ignoringFields("version", "checkedAt", "contentHash", "printed", "matching.maxExactTokens", "matching.preferLongerMark",
                        "normalization", "sourceLinks").isEqualTo(before);
        assertThat(ruleset.normalization()).isEqualTo(before.normalization());
        assertThat(ruleset.sourceLinks().templates()).hasSameSizeAs(before.sourceLinks().templates());
    }
}
