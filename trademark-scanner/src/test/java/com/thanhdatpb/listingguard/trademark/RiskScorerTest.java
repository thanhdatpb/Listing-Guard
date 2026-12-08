package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.DistinctivenessSignals;
import com.thanhdatpb.listingguard.trademark.catalog.EnrichedMarkSignals;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The risk scorer v0 (ADR-092, PHASE-1 step 6): the ruleset section, the weighted score, the only-lowers rule,
 * the hard floors, the missing-data rule and the fingerprint. Everything is invented.
 */
class RiskScorerTest {

    static final String RULESET_12D = "rulesets/trademark-risk-2026-12d.yaml";
    private static final Set<String> WORDS = Set.of("shirt", "mug", "love", "mom", "family", "garden", "coffee",
            "river", "summer", "wonder");

    private final TrademarkRuleset ruleset = withWords(RULESET_12D, WORDS);
    private final TextNormalizer normalizer = new TextNormalizer(ruleset.normalization());
    private final RiskScorer scorer = new RiskScorer(ruleset.riskScorer(), null);

    private static TrademarkRuleset withWords(String path, Set<String> words) {
        String text = TestRulesets.text(path);
        String pinned = TrademarkRulesetLoader.parse(text).noise().listSha256();
        return TrademarkRulesetLoader.parse(text.replace(pinned, NoiseReduction.sha256Of(words))).withCommonWords(words);
    }

    private static CatalogMark strong(String name, Integer... classes) {
        return new CatalogMark(name, name, List.of(classes), MarkStatus.REGISTERED, false, List.of(),
                new DistinctivenessSignals(1, 1L, 1, DistinctivenessSignals.MarkKind.STANDARD_CHARACTER, false,
                        DistinctivenessSignals.Tier.STRONG, DistinctivenessSignals.Reason.UNIQUE_OWNER_WORD, 1L));
    }

    private static CatalogMark common(String name, long serials, long owners, Integer... classes) {
        return new CatalogMark(name, name, List.of(classes), MarkStatus.REGISTERED, false, List.of(),
                new DistinctivenessSignals(1, serials, 1, DistinctivenessSignals.MarkKind.STANDARD_CHARACTER, true,
                        DistinctivenessSignals.Tier.WEAK, DistinctivenessSignals.Reason.COMMON_OR_REPEATED, owners));
    }

    private RiskScorer.Input input(CatalogMark mark, String fieldName, String text, int tokenFrom, int tokenTo,
                                   Set<Integer> productClasses, RiskLevel level) {
        NormalizedField field = new NormalizedField(fieldName, text, normalizer.tokenize(text));
        int start = field.tokens().get(tokenFrom).start();
        int end = field.tokens().get(tokenTo).end();
        return new RiskScorer.Input(mark, fieldName, field, tokenFrom, tokenTo, start, end, productClasses, level);
    }

    @Test
    void ruleset12dLoadsAndOlderRulesetsHaveNoScorer() {
        assertThat(ruleset.version()).isEqualTo("trademark-risk-2026-12d");
        assertThat(ruleset.riskScorer()).isNotNull();
        assertThat(ruleset.riskScorer().version()).isEqualTo("risk-scorer-0");
        assertThat(ruleset.riskScorer().thresholds().high()).isEqualTo(70);
        assertThat(ruleset.riskScorer().thresholds().medium()).isEqualTo(40);
        assertThat(ruleset.riskScorer().thresholds().low()).isEqualTo(10);
        assertThat(ruleset.riskScorer().maxScore()).isEqualTo(100);
        assertThat(TestRulesets.shipped().riskScorer()).isNull();
        assertThat(TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12c.yaml").riskScorer()).isNull();
        assertThat(TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12b.yaml").riskScorer()).isNull();
    }

    @Test
    void loaderRefusesBadThresholdsAndWeightsOver100() {
        String text = TestRulesets.text(RULESET_12D);
        String badThresholds = text.replace("high: 70\n    medium: 40", "high: 40\n    medium: 40");
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(badThresholds))
                .hasMessageContaining("must fall strictly");
        String heavy = text.replace("title_start: 10", "title_start: 30")
                .replace("all_caps: 5", "all_caps: 30")
                .replace("multi_word: 5", "multi_word: 30");
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(heavy))
                .hasMessageContaining("over the 0–100 scale");
        String unknown = text.replace("goods_overlap: 5", "goods_overlap: 5\n    invented: 1");
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(unknown))
                .hasMessageContaining("Unknown key 'invented'");
    }

    @Test
    void strongUniqueMarkAtTitleStartInCapsScoresHigh() {
        RiskScore score = scorer.score(ruleset,
                input(strong("zorvex", 25), "title", "ZORVEX tee", 0, 0, Set.of(25), RiskLevel.HIGH));
        assertThat(score.score()).isEqualTo(90);
        assertThat(score.proposedLevel()).isEqualTo(RiskScore.Level.HIGH);
        assertThat(score.reasons()).containsExactly("same_mark_count=1 (+20)", "owner_count_same_mark=1 (+20)",
                "dictionary_word=false (+10)");
        assertThat(score.missingFeatures()).isEmpty();
    }

    @Test
    void commonWordWithManyOwnersScoresLow() {
        RiskScore score = scorer.score(ruleset,
                input(common("shirt", 47, 12, 25), "title", "Shirt tee", 0, 0, Set.of(25), RiskLevel.MEDIUM));
        assertThat(score.score()).isEqualTo(35);
        assertThat(score.proposedLevel()).isEqualTo(RiskScore.Level.LOW);
        assertThat(score.reasons()).containsExactly("title_start=true (+10)", "mark_kind=STANDARD_CHARACTER (+5)",
                "status=REGISTERED (+5)");
        assertThat(score.missingFeatures()).isEmpty();
    }

    @Test
    void missingDataIsNeutralAndRecorded() {
        CatalogMark bare = new CatalogMark("zorvex", "zorvex", List.of(), null, false);
        RiskScore score = scorer.score(ruleset,
                input(bare, "title", "Zorvex tee", 0, 0, Set.of(25), RiskLevel.HIGH));
        assertThat(score.score()).isEqualTo(20);
        assertThat(score.proposedLevel()).isEqualTo(RiskScore.Level.LOW);
        assertThat(score.missingFeatures()).containsExactly("same_mark_count", "owner_count_same_mark",
                "dictionary_word", "mark_kind", "status", "goods_overlap");
        assertThat(score.reasons()).containsExactly("title_start=true (+10)", "field=title (+5)",
                "not_next_to_product_word=true (+5)");
    }

    @Test
    void bundleSignalsOverrideDistinctivenessWhenPresent() {
        RiskScorer withBundle = new RiskScorer(ruleset.riskScorer(),
                mark -> new EnrichedMarkSignals(47L, 12L, true, null, null, null));
        RiskScore score = withBundle.score(ruleset,
                input(strong("zorvex", 25), "title", "ZORVEX tee", 0, 0, Set.of(25), RiskLevel.HIGH));
        assertThat(score.score()).isEqualTo(40);
        assertThat(score.proposedLevel()).isEqualTo(RiskScore.Level.MEDIUM);
        assertThat(score.reasons()).containsExactly("title_start=true (+10)", "mark_kind=STANDARD_CHARACTER (+5)",
                "status=REGISTERED (+5)");
        assertThat(score.missingFeatures()).isEmpty();
    }

    @Test
    void inspiredByPatternAddsPoints() {
        RiskScorer.Input inspired = input(strong("zorvex", 25), "title", "tee inspired by zorvex", 3, 3,
                Set.of(25), RiskLevel.HIGH);
        RiskScorer.Input plain = input(strong("zorvex", 25), "title", "tee about zorvex", 2, 2,
                Set.of(25), RiskLevel.HIGH);
        assertThat(scorer.score(ruleset, inspired).score()).isEqualTo(80);
        assertThat(scorer.score(ruleset, plain).score()).isEqualTo(75);
    }

    @Test
    void onlyLowersAndBrandNeverLowers() {
        // a fuzzy MEDIUM finding of a strong mark: the band is HIGH, the proposal stays MEDIUM
        RiskScore fuzzy = scorer.score(ruleset,
                input(strong("zorvex", 25), "title", "ZORVEX tee", 0, 0, Set.of(25), RiskLevel.MEDIUM));
        assertThat(fuzzy.score()).isEqualTo(90);
        assertThat(fuzzy.proposedLevel()).isEqualTo(RiskScore.Level.MEDIUM);
        // the same mark in the brand field: the band is LOW, the proposal stays HIGH
        RiskScore brand = scorer.score(ruleset,
                input(common("shirt", 47, 12, 25), "brand", "Shirt", 0, 0, Set.of(25), RiskLevel.HIGH));
        assertThat(brand.score()).isEqualTo(25);
        assertThat(brand.proposedLevel()).isEqualTo(RiskScore.Level.HIGH);
    }

    @Test
    void scannerRecordsShadowEvidenceAndLeavesTheLevelUnchanged() {
        TrademarkScanner shadow = new TrademarkScanner(ruleset,
                new InMemoryTrademarkCatalog("invented", List.of(strong("zorvex", 25))), scorer);
        TrademarkResult result = shadow.scan(new TrademarkCheckInput("ZORVEX tee", List.of(), List.of(), null, null,
                null, null, null), Watchlist.EMPTY, new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE));
        assertThat(result.findings()).hasSize(1);
        TrademarkFinding finding = result.findings().get(0);
        assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(finding.evidence().riskScore()).isEqualTo(90);
        assertThat(finding.evidence().proposedLevel()).isEqualTo(RiskScore.Level.HIGH);
        assertThat(finding.evidence().riskReasons()).hasSize(3);
        assertThat(finding.evidence().riskMissingFeatures()).isEmpty();
    }

    @Test
    void scannerWithoutScorerLeavesNoShadowEvidenceAndWatchlistIsNeverScored() {
        TrademarkScanner plain = new TrademarkScanner(ruleset,
                new InMemoryTrademarkCatalog("invented", List.of(strong("zorvex", 25))));
        TrademarkResult result = plain.scan(new TrademarkCheckInput("ZORVEX tee", List.of(), List.of(), null, null,
                null, null, null), Watchlist.EMPTY, new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE));
        assertThat(result.findings()).hasSize(1);
        assertThat(result.findings().get(0).evidence().riskScore()).isNull();
        assertThat(result.findings().get(0).evidence().proposedLevel()).isNull();

        TrademarkScanner shadow = new TrademarkScanner(ruleset,
                new InMemoryTrademarkCatalog("invented", List.of(strong("zorvex", 25))), scorer);
        Watchlist watchlist = new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                List.of(new WatchlistEntry("w", "Zorvex", List.of(), List.of(), null, null)));
        TrademarkResult watched = shadow.scan(new TrademarkCheckInput("Zorvex tee", List.of(), List.of(), null, null,
                null, null, null), watchlist, new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE));
        assertThat(watched.findings()).hasSize(1);
        assertThat(watched.findings().get(0).risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(watched.findings().get(0).evidence().riskScore()).isNull();
    }

    @Test
    void fingerprintGainsTheScorerVersionOnlyWhenTheScorerIsOn() {
        TrademarkScanner plain = new TrademarkScanner(ruleset,
                new InMemoryTrademarkCatalog("invented", List.of(strong("zorvex", 25))));
        TrademarkScanner shadow = new TrademarkScanner(ruleset,
                new InMemoryTrademarkCatalog("invented", List.of(strong("zorvex", 25))), scorer);
        AnalysisFingerprint off = plain.fingerprint(Map.of());
        AnalysisFingerprint on = shadow.fingerprint(Map.of());
        assertThat(off.descriptor()).doesNotContain("risk_scorer_version");
        assertThat(off).isEqualTo(AnalysisFingerprint.of(ruleset, AlgorithmVersions.CURRENT, Map.of()));
        assertThat(on.descriptor()).contains("risk_scorer_version=risk-scorer-0");
        assertThat(on.value()).isNotEqualTo(off.value());
    }
}
