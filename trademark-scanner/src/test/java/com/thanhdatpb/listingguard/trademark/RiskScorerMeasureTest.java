package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.MarkBundleSignals;
import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.catalog.RiskSignalLookup;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Verifies shadow {@code risk-scorer-0} on {@code trademark-risk-2026-12d.yaml} and measures it on
 * {@code eval/listing/trademark/fp1.tsv} alongside synthetic enriched bundle signals (ADR-092, ADR-093).
 */
class RiskScorerMeasureTest {

    static final String SCORER_RULESET = "rulesets/trademark-risk-2026-12d.yaml";
    private static final Path ROOT = Path.of("..");
    private static final Set<String> SET_WORDS = Set.of("shirt", "mug", "love", "mom", "family", "garden", "coffee",
            "river", "summer", "wonder");

    private static final List<CatalogMark> SET_MARKS = List.of(
            registeredMark("zorvex", 25, 4, MarkRegister.PRINCIPAL),
            registeredMark("harborline", 25, 4, MarkRegister.PRINCIPAL),
            registeredMark("blue harbor", 25, 4, MarkRegister.PRINCIPAL),
            registeredMark("shirt", 25, 4, MarkRegister.PRINCIPAL),
            registeredMark("mug", 21, 4, MarkRegister.PRINCIPAL),
            registeredMark("love", 25, 4, MarkRegister.PRINCIPAL),
            registeredMark("mom", 25, 4, MarkRegister.PRINCIPAL),
            registeredMark("family", 25, 4, MarkRegister.PRINCIPAL),
            registeredMark("garden", 30, 4, MarkRegister.PRINCIPAL),
            registeredMark("coffee", 30, 4, MarkRegister.PRINCIPAL),
            registeredMark("river", 41, 4, MarkRegister.PRINCIPAL),
            registeredMark("summer", 11, 4, MarkRegister.PRINCIPAL),
            registeredMark("wonder", 16, 4, MarkRegister.PRINCIPAL));

    private static final RiskSignalLookup SYNTHETIC_SIGNALS = new RiskSignalLookup() {
        private final Map<String, MarkBundleSignals> data = Map.ofEntries(
                Map.entry("zorvex", new MarkBundleSignals(
                        1, 1, false, 0.5, Set.of(), 2, 4, MarkRegister.PRINCIPAL,
                        new FamousEntity("Q101", "Zorvex", "zorvex", List.of(), List.of(),
                                FamousEntity.Kind.BRAND, "synth-bundle-1"))),
                Map.entry("harborline", new MarkBundleSignals(
                        1, 1, false, 0.8, Set.of(), 25, 4, MarkRegister.PRINCIPAL, null)),
                Map.entry("blue harbor", new MarkBundleSignals(
                        1, 1, false, null, Set.of(), 5, 4, MarkRegister.PRINCIPAL, null)),
                Map.entry("love", crowdedCommonSignals(45, 22, 6.2)),
                Map.entry("mom", crowdedCommonSignals(32, 18, 5.8)),
                Map.entry("family", crowdedCommonSignals(28, 15, 5.7)),
                Map.entry("garden", crowdedCommonSignals(19, 9, 5.1)),
                Map.entry("coffee", crowdedCommonSignals(24, 14, 5.5)),
                Map.entry("river", crowdedCommonSignals(15, 8, 5.0)),
                Map.entry("summer", crowdedCommonSignals(22, 11, 5.4)),
                Map.entry("wonder", crowdedCommonSignals(17, 10, 5.2)),
                Map.entry("shirt", new MarkBundleSignals(
                        18, 10, true, 5.4, Set.of("shirt"), 2, 3, MarkRegister.SUPPLEMENTAL, null)),
                Map.entry("mug", new MarkBundleSignals(
                        20, 12, true, 5.3, Set.of("mug"), 2, 3, MarkRegister.SUPPLEMENTAL, null))
        );

        @Override
        public String bundleVersion() {
            return "synth-bundle-1";
        }

        @Override
        public Map<String, MarkBundleSignals> findSignals(Collection<String> normalizedMarks) {
            Map<String, MarkBundleSignals> result = new LinkedHashMap<>();
            for (String mark : normalizedMarks) {
                if (data.containsKey(mark)) {
                    result.put(mark, data.get(mark));
                }
            }
            return result;
        }
    };

    private static MarkBundleSignals crowdedCommonSignals(int serials, int owners, double zipf) {
        return new MarkBundleSignals(serials, owners, true, zipf, Set.of(), 1, 3, MarkRegister.SUPPLEMENTAL, null);
    }

    private static CatalogMark registeredMark(String name, int niceClass, int draw, MarkRegister reg) {
        return new CatalogMark(name, name, List.of(niceClass), MarkStatus.REGISTERED, false,
                List.of("uspto:90000001"), null, draw, reg);
    }

    private static TrademarkRuleset withWords(String path) {
        String text = TestRulesets.text(path);
        String pinned = TrademarkRulesetLoader.parse(text).noise().listSha256();
        return TrademarkRulesetLoader.parse(text.replace(pinned, NoiseReduction.sha256Of(SET_WORDS)))
                .withCommonWords(SET_WORDS);
    }

    private static String dash(String value) {
        return "-".equals(value) ? null : value;
    }

    @Test
    void shadowFlagOffLeavesFindingsAndFingerprintUnchanged() {
        TrademarkRuleset ruleset = withWords(SCORER_RULESET);
        assertThat(ruleset.riskScorer()).isNotNull();
        assertThat(ruleset.riskScorer().version()).isEqualTo(AlgorithmVersions.RISK_SCORER_0);

        InMemoryTrademarkCatalog catalog = new InMemoryTrademarkCatalog("synth-cat-1", SET_MARKS);
        TrademarkScanner offScanner = new TrademarkScanner(ruleset, catalog);
        TrademarkScanner onScanner = new TrademarkScanner(ruleset, catalog, SYNTHETIC_SIGNALS, true);

        TrademarkCheckInput input = new TrademarkCheckInput(
                "Inspired by ZORVEX vintage shirt", List.of(), List.of(), null, null, null, null, "apparel");
        TrademarkResult offResult = offScanner.scan(input);
        TrademarkResult onResult = onScanner.scan(input);

        assertThat(offScanner.scorerActive()).isFalse();
        assertThat(onScanner.scorerActive()).isTrue();
        assertThat(offScanner.fingerprint(Map.of()).descriptor()).doesNotContain("risk_scorer_version=");
        assertThat(onScanner.fingerprint(Map.of()).descriptor()).contains("risk_scorer_version=risk-scorer-0");
        assertThat(onScanner.fingerprint(Map.of()).value()).isNotEqualTo(offScanner.fingerprint(Map.of()).value());

        assertThat(onResult.riskLevel()).isEqualTo(offResult.riskLevel());
        assertThat(offResult.findings()).allSatisfy(f -> {
            assertThat(f.evidence().riskScore()).isNull();
            assertThat(f.evidence().proposedRiskLevel()).isNull();
            assertThat(f.evidence().reasons()).isNull();
            assertThat(f.evidence().dataVersions()).isNull();
        });

        TrademarkFinding zorvex = onResult.findings().stream()
                .filter(f -> "zorvex".equals(f.evidence().normalizedToken())).findFirst().orElseThrow();
        assertThat(zorvex.evidence().riskScore()).isGreaterThanOrEqualTo(70);
        assertThat(zorvex.evidence().proposedRiskLevel()).isEqualTo(ProposedRiskLevel.HIGH);
        assertThat(zorvex.evidence().floorReason()).isEqualTo("FAMOUS_ENTITY:Q101");
        assertThat(zorvex.evidence().reasons()).hasSizeBetween(1, 3);
        assertThat(zorvex.evidence().dataVersions()).isEqualTo(
                new DataVersions("synth-cat-1", "synth-bundle-1", AlgorithmVersions.RISK_SCORER_0));
    }

    @Test
    void hardSafetyFloorsNeverWeakenAndMissingSignalsContributeZero() {
        TrademarkRuleset ruleset = withWords(SCORER_RULESET);
        InMemoryTrademarkCatalog catalog = new InMemoryTrademarkCatalog("synth-cat-1", SET_MARKS);
        TrademarkScanner scanner = new TrademarkScanner(ruleset, catalog, RiskSignalLookup.EMPTY, true);

        Watchlist watchlist = new Watchlist(
                WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                List.of(new WatchlistEntry("w1", "love", List.of(), List.of(), null, "protected client mark")));

        TrademarkCheckInput brandAndWatchlist = new TrademarkCheckInput(
                "love mug for birthday", List.of(), List.of(), null, "love", "love", null, null);
        TrademarkResult result = scanner.scan(brandAndWatchlist, watchlist);

        assertThat(result.riskLevel()).isEqualTo(RiskLevel.HIGH);
        assertThat(result.findings()).anySatisfy(f -> {
            assertThat(f.evidence().floorReason()).isIn("WATCHLIST", "PROTECTED_FIELD");
            assertThat(f.risk()).isEqualTo(RiskLevel.HIGH);
            assertThat(f.evidence().proposedRiskLevel()).isEqualTo(ProposedRiskLevel.HIGH);
        });
    }

    @Test
    void measureFp1SyntheticSetHoldsAllGateCasesAndReducesHarmlessInShadow() throws IOException {
        TrademarkRuleset baselineRuleset = withWords(ProductTypeWordTest.SHIPPED);
        TrademarkRuleset shadowRuleset = withWords(SCORER_RULESET);
        InMemoryTrademarkCatalog catalog = new InMemoryTrademarkCatalog("invented", SET_MARKS);

        TrademarkScanner baseline = new TrademarkScanner(baselineRuleset, catalog);
        TrademarkScanner shadow = new TrademarkScanner(shadowRuleset, catalog, SYNTHETIC_SIGNALS, true);

        int realTotal = 0;
        int realCaughtReported = 0;
        int realCaughtProposed = 0;
        int harmlessTotal = 0;
        int harmlessHighMedBaseline = 0;
        int harmlessHighMedProposed = 0;
        StringBuilder report = new StringBuilder("# Risk Scorer v0 Shadow Measurement\n\n");
        report.append("| Case | Group | Baseline Level | Shadow Reported | Proposed Level | Top Score |\n")
                .append("| --- | --- | --- | --- | --- | --- |\n");

        for (String line : Files.readAllLines(ROOT.resolve("eval/listing/trademark/fp1.tsv"), StandardCharsets.UTF_8)
                .stream().skip(1).toList()) {
            String[] c = line.split("\\t", -1);
            TrademarkCheckInput input = new TrademarkCheckInput(
                    dash(c[3]), List.of(), List.of(), null, dash(c[4]), dash(c[5]), null, null);
            Set<Integer> project = dash(c[7]) == null ? Set.of()
                    : java.util.Arrays.stream(c[7].split(",")).map(Integer::valueOf).collect(Collectors.toSet());
            Watchlist watchlist = dash(c[8]) == null ? Watchlist.EMPTY : new Watchlist(
                    WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                    List.of(new WatchlistEntry("w", c[8], List.of(), List.of(), null, null,
                            dash(c[9]) == null ? List.of() : List.of(dash(c[9]).split(";")),
                            WatchlistEntry.MatchKind.of(dash(c[10])))));
            ListingClasses classes = ListingClasses.resolve(shadowRuleset.noise(), c[2], dash(c[6]), project).orElse(null);

            TrademarkResult baseRes = baseline.scan(input, watchlist, classes);
            TrademarkResult shadowRes = shadow.scan(input, watchlist, classes);

            // Shadow reported risk must remain byte-for-byte identical to baseline 12c.
            assertThat(shadowRes.riskLevel()).isEqualTo(baseRes.riskLevel());

            ProposedRiskLevel maxProposed = shadowRes.findings().stream()
                    .map(f -> f.evidence().proposedRiskLevel())
                    .filter(java.util.Objects::nonNull)
                    .max(java.util.Comparator.comparingInt(Enum::ordinal))
                    .orElse(ProposedRiskLevel.LOW);
            int maxScore = shadowRes.findings().stream()
                    .map(f -> f.evidence().riskScore())
                    .filter(java.util.Objects::nonNull)
                    .mapToInt(Integer::intValue)
                    .max().orElse(0);

            report.append("| ").append(c[0]).append(" | ").append(c[1]).append(" | ")
                    .append(baseRes.riskLevel()).append(" | ").append(shadowRes.riskLevel()).append(" | ")
                    .append(maxProposed).append(" | ").append(maxScore).append(" |\n");

            if ("REAL_RISK".equals(c[1])) {
                realTotal++;
                if (baseRes.riskLevel().ordinal() >= RiskLevel.MEDIUM.ordinal()) {
                    realCaughtReported++;
                }
                if (maxProposed.ordinal() >= ProposedRiskLevel.MEDIUM.ordinal()) {
                    realCaughtProposed++;
                }
            } else {
                harmlessTotal++;
                if (baseRes.riskLevel().ordinal() >= RiskLevel.MEDIUM.ordinal()) {
                    harmlessHighMedBaseline++;
                }
                if (maxProposed.ordinal() >= ProposedRiskLevel.MEDIUM.ordinal()) {
                    harmlessHighMedProposed++;
                }
            }
        }

        assertThat(realCaughtReported).isEqualTo(12);
        assertThat(realCaughtProposed).isEqualTo(realCaughtReported);
        assertThat(harmlessHighMedProposed).isLessThanOrEqualTo(harmlessHighMedBaseline);
        report.append("\nREAL_RISK caught: baseline ").append(realCaughtReported).append('/').append(realTotal)
                .append(", proposed ").append(realCaughtProposed).append('/').append(realTotal).append('\n');
        report.append("HARMLESS HIGH/MEDIUM: baseline ").append(harmlessHighMedBaseline).append('/').append(harmlessTotal)
                .append(", proposed ").append(harmlessHighMedProposed).append('/').append(harmlessTotal).append('\n');
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/risk-scorer-measure.md"), report.toString(), StandardCharsets.UTF_8);
    }
}
