package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.DistinctivenessSignals;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Writes the synthetic inputs for {@code scripts/baseline-measure.py} in shadow mode (PHASE-1 step 6): the
 * labelled TSV in the step-4 format and the findings TSV with the scanner's levels under the baseline variant
 * (the level the listing shows today, ruleset 12c) and the shadow variant (the scorer's proposed level, ruleset
 * 12d with the scorer on), for the synthetic {@code eval/listing/trademark/fp1.tsv} cases. Everything is
 * invented: the same invented catalog and word list as {@link RiskScorerMeasureTest}, the same watchlists, and
 * the same scanner. The files land in {@code target/}; the committed copies live at
 * {@code eval/listing/trademark/shadow-synthetic/labelled.tsv} and {@code findings.tsv} (copy them there and
 * regenerate the example report with the script — see {@code docs/risk-scorer-shadow.md}).
 *
 * <p>The labelled rows are the union of the findings of both variants, so a finding the scorer would remove
 * entirely would still have a row; here the sets are identical, because the scorer only proposes levels and
 * never removes a finding. The labelled file's {@code risk_level} is the baseline (12c) level, mapped
 * {@code INFO} to {@code LOW}, the step-4 vocabulary. The per-finding level keeps {@code LOW} distinct from
 * {@code NONE}: a proposed LOW the ruleset already lowered is {@code INFO} in both variants.
 */
class ShadowSyntheticFindingsTest {

    private static final Path ROOT = Path.of("..");
    private static final Path OUT = Path.of("target");
    private static final Set<String> SET_WORDS = Set.of("shirt", "mug", "love", "mom", "family", "garden", "coffee",
            "river", "summer", "wonder");
    private static final List<CatalogMark> SET_MARKS = List.of(
            mark("zorvex", 1, 1, false, 25), mark("harborline", 1, 1, false, 25),
            mark("blue harbor", 1, 1, false, 25),
            mark("shirt", 47, 12, true, 25), mark("mug", 38, 9, true, 21), mark("love", 52, 15, true, 25),
            mark("mom", 41, 11, true, 25), mark("family", 44, 10, true, 25), mark("garden", 35, 8, true, 30),
            mark("coffee", 48, 13, true, 30), mark("river", 33, 7, true, 41), mark("summer", 29, 6, true, 11),
            mark("wonder", 31, 9, true, 16));

    /** The 15 columns of the step-4 labelled TSV; must match {@code scripts/baseline-measure.py}. */
    private static final List<String> LABELLED_HEADER = List.of("listing_id", "sku", "marketplace", "field",
            "matched_text", "mark", "serial", "source", "risk_level", "ruleset_version", "catalog_version",
            "stratum", "verdict", "labeler", "note");
    /** The 10 columns of the findings TSV; must match {@code scripts/baseline-measure.py}. */
    private static final List<String> FINDINGS_HEADER = List.of("listing_id", "field", "matched_text", "mark",
            "serial", "source", "variant", "level", "ruleset_version", "catalog_version");

    private static final String BASELINE_RULESET = "trademark-risk-2026-12c";
    private static final String SHADOW_RULESET = "trademark-risk-2026-12d";

    private final TrademarkRuleset baselineRuleset = withWords("rulesets/" + BASELINE_RULESET + ".yaml", SET_WORDS);
    private final TrademarkRuleset shadowRuleset = withWords("rulesets/" + SHADOW_RULESET + ".yaml", SET_WORDS);
    private final RiskScorer scorer = new RiskScorer(shadowRuleset.riskScorer(), null);

    private static CatalogMark mark(String name, long serials, long owners, boolean dictionary, Integer... classes) {
        return new CatalogMark(name, name, List.of(classes), MarkStatus.REGISTERED, false, List.of(),
                new DistinctivenessSignals(1, serials, 1, DistinctivenessSignals.MarkKind.STANDARD_CHARACTER,
                        dictionary, dictionary ? DistinctivenessSignals.Tier.WEAK : DistinctivenessSignals.Tier.STRONG,
                        dictionary ? DistinctivenessSignals.Reason.COMMON_OR_REPEATED
                                : DistinctivenessSignals.Reason.UNIQUE_OWNER_WORD,
                        owners));
    }

    private static TrademarkRuleset withWords(String ruleset, Set<String> words) {
        String text = TestRulesets.text(ruleset);
        String pinned = TrademarkRulesetLoader.parse(text).noise().listSha256();
        return TrademarkRulesetLoader.parse(text.replace(pinned, NoiseReduction.sha256Of(words))).withCommonWords(words);
    }

    private static String dash(String value) {
        return "-".equals(value) ? null : value;
    }

    private static String cell(String value) {
        return value == null ? "" : value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /** One finding, as the two TSVs join it: the finding key of the kappa script. */
    private record Finding(String listingId, String field, String matchedText, String mark, String serial,
                           String source, String catalogVersion, String level, List<AdjustmentReason> adjustments,
                           RiskScore.Level proposedLevel) {
        String key() {
            return String.join("\u0001", listingId, field, matchedText, mark, serial);
        }
    }

    private static Finding of(String listingId, TrademarkFinding finding) {
        Evidence evidence = finding.evidence();
        String mark = evidence.watchlist() == null ? evidence.matchedMark() : evidence.watchlist().mark();
        String serial = evidence.watchlist() == null
                ? (evidence.sourceIds().isEmpty() ? "-" : evidence.sourceIds().get(0))
                : (evidence.watchlist().serialNumber() == null ? "-" : evidence.watchlist().serialNumber());
        return new Finding(listingId, evidence.field(), evidence.snippet(), mark, serial,
                evidence.watchlist() == null ? "CATALOG" : "WATCHLIST", evidence.catalogVersion(), level(finding),
                evidence.riskAdjustments().stream().map(RiskAdjustment::reason).toList(), evidence.proposedLevel());
    }

    /** The per-finding level: the scanner's level, with a common-word-lowered LOW shown as INFO. */
    private static String level(TrademarkFinding finding) {
        if (finding.risk() == RiskLevel.LOW) {
            boolean lowered = finding.evidence().riskAdjustments().stream().anyMatch(a -> a.reason() == AdjustmentReason.COMMON_WORD
                    || a.reason() == AdjustmentReason.OUTSIDE_PRODUCT_CLASSES);
            return lowered ? "INFO" : "LOW";
        }
        return finding.risk().name();
    }

    /**
     * The shadow variant's level for a finding: its proposed level, a proposed LOW the ruleset already lowered
     * shown as INFO, an unscored finding (watchlist) at its reported level.
     */
    private static String shadowLevel(Finding finding) {
        if (finding.proposedLevel() == null) {
            return finding.level();
        }
        if (finding.proposedLevel() == RiskScore.Level.LOW && !finding.adjustments().isEmpty()) {
            return "INFO";
        }
        return finding.proposedLevel().name();
    }

    /** The step-4 stratum of a finding, from the baseline scan. */
    private static String stratum(Finding finding) {
        boolean lowered = finding.adjustments().stream().anyMatch(reason -> reason == AdjustmentReason.COMMON_WORD
                || reason == AdjustmentReason.PRODUCT_TYPE_WORD
                || reason == AdjustmentReason.OUTSIDE_PRODUCT_CLASSES);
        if (finding.field().equals("brand") || finding.field().equals("shop_name")
                || ("HIGH".equals(finding.level()) && !lowered)) {
            return "KNOWN_BRAND";
        }
        if (lowered) {
            return "COMMON_WORD";
        }
        return "ORDINARY";
    }

    private static int rank(String level) {
        return List.of("NONE", "INFO", "LOW", "MEDIUM", "HIGH").indexOf(level);
    }

    @Test
    void writeSyntheticShadowInputs() throws IOException {
        TrademarkScanner baselineScanner = new TrademarkScanner(baselineRuleset,
                new InMemoryTrademarkCatalog("invented", SET_MARKS));
        TrademarkScanner shadowScanner = new TrademarkScanner(shadowRuleset,
                new InMemoryTrademarkCatalog("invented", SET_MARKS), scorer);
        Map<String, Finding> baselineByKey = new TreeMap<>();
        Map<String, Finding> shadowByKey = new TreeMap<>();
        Map<String, String> verdictByListing = new LinkedHashMap<>();
        Map<String, String> marketplaceByListing = new LinkedHashMap<>();
        for (String line : Files.readAllLines(ROOT.resolve("eval/listing/trademark/fp1.tsv"), StandardCharsets.UTF_8).stream().skip(1).toList()) {
            String[] c = line.split("\\t", -1);
            String listingId = "fp1-" + c[0];
            TrademarkCheckInput input = new TrademarkCheckInput(dash(c[3]), List.of(), List.of(), null, dash(c[4]), dash(c[5]), null, null);
            Set<Integer> project = dash(c[7]) == null ? Set.of()
                    : java.util.Arrays.stream(c[7].split(",")).map(Integer::valueOf).collect(java.util.stream.Collectors.toSet());
            Watchlist watchlist = dash(c[8]) == null ? Watchlist.EMPTY : new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                    List.of(new WatchlistEntry("w", c[8], List.of(), List.of(), null, null,
                            dash(c[9]) == null ? List.of() : List.of(dash(c[9]).split(";")),
                            WatchlistEntry.MatchKind.of(dash(c[10])))));
            ListingClasses classes = ListingClasses.resolve(shadowRuleset.noise(), c[2], dash(c[6]), project).orElse(null);
            TrademarkResult baselineResult = baselineScanner.scan(input, watchlist, classes);
            TrademarkResult shadowResult = shadowScanner.scan(input, watchlist, classes);
            for (TrademarkFinding finding : baselineResult.findings()) {
                if (finding.evidence().matchedMark() == null && finding.evidence().watchlist() == null) {
                    continue;
                }
                Finding found = of(listingId, finding);
                baselineByKey.put(found.key(), found);
            }
            for (TrademarkFinding finding : shadowResult.findings()) {
                if (finding.evidence().matchedMark() == null && finding.evidence().watchlist() == null) {
                    continue;
                }
                Finding found = of(listingId, finding);
                shadowByKey.put(found.key(), found);
            }
            verdictByListing.put(listingId, c[1]);
            marketplaceByListing.put(listingId, c[2]);
            // the reported level never moves in shadow mode
            assertThat(shadowResult.findings().stream().map(f -> f.risk().name()).toList())
                    .isEqualTo(baselineResult.findings().stream().map(f -> f.risk().name()).toList());
        }
        // the scorer only proposes levels: it never adds or removes a finding
        assertThat(shadowByKey.keySet()).isEqualTo(baselineByKey.keySet());
        // 28 cases minus the five the scanner never finds or skips: spaced letters, "moment", "muggy",
        // and the two safe-context watchlist matches.
        assertThat(baselineByKey).hasSize(23);

        List<String> labelled = new ArrayList<>();
        labelled.add(String.join("\t", LABELLED_HEADER));
        List<String> findings = new ArrayList<>();
        findings.add(String.join("\t", FINDINGS_HEADER));
        for (String key : baselineByKey.keySet()) {
            Finding baselineFinding = baselineByKey.get(key);
            Finding shadowFinding = shadowByKey.get(key);
            String riskLevel = "INFO".equals(baselineFinding.level()) ? "LOW" : baselineFinding.level();
            labelled.add(String.join("\t",
                    cell(baselineFinding.listingId()), cell(baselineFinding.listingId()), cell(marketplaceByListing.get(baselineFinding.listingId())),
                    cell(baselineFinding.field()), cell(baselineFinding.matchedText()), cell(baselineFinding.mark()), cell(baselineFinding.serial()),
                    cell(baselineFinding.source()), riskLevel, BASELINE_RULESET, cell(baselineFinding.catalogVersion()),
                    stratum(baselineFinding), verdictByListing.get(baselineFinding.listingId()), "shadow-fixture", ""));
            findings.add(String.join("\t",
                    cell(baselineFinding.listingId()), cell(baselineFinding.field()), cell(baselineFinding.matchedText()),
                    cell(baselineFinding.mark()), cell(baselineFinding.serial()), cell(baselineFinding.source()),
                    "baseline", baselineFinding.level(), BASELINE_RULESET, cell(baselineFinding.catalogVersion())));
            findings.add(String.join("\t",
                    cell(baselineFinding.listingId()), cell(baselineFinding.field()), cell(baselineFinding.matchedText()),
                    cell(baselineFinding.mark()), cell(baselineFinding.serial()), cell(baselineFinding.source()),
                    "shadow", shadowLevel(shadowFinding), SHADOW_RULESET,
                    cell(shadowFinding.catalogVersion())));
        }
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("shadow-labelled-synthetic.tsv"), String.join("\n", labelled) + "\n", StandardCharsets.UTF_8);
        Files.writeString(OUT.resolve("shadow-findings-synthetic.tsv"), String.join("\n", findings) + "\n", StandardCharsets.UTF_8);
    }
}
