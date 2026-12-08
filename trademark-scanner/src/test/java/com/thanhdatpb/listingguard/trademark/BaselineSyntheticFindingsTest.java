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
 * Writes the synthetic inputs for {@code scripts/baseline-measure.py} (PHASE-1 step 5): the labelled TSV in the
 * step-4 format and the findings TSV with the scanner's levels under both baseline variants, for the synthetic
 * {@code eval/listing/trademark/fp1.tsv} cases. Everything is invented: the same invented catalog and word list as
 * {@link Fp1MeasureTest}, the same watchlists (without safe contexts for the noise-off scan, with them for the
 * noise-on scan), and the same scanner. The files land in {@code target/}; the committed copies live at
 * {@code eval/listing/trademark/baseline-synthetic/labelled.tsv} and {@code findings.tsv} (copy them there and
 * regenerate the example report with the script — see {@code docs/baseline-measurement.md}).
 *
 * <p>The labelled rows are the union of the findings of both variants, so a finding noise reduction removes entirely
 * (a safe-context match under 12c) still has a row: its noise-on level is {@code NONE}. The labelled file's
 * {@code risk_level} is the noise-off (11b) level — every union row has one, because 12c only lowers or skips what
 * 11b finds — mapped {@code INFO} to {@code LOW}, the step-4 vocabulary. The per-finding level keeps {@code LOW}
 * distinct from {@code NONE} (unlike {@link Fp1MeasureTest#level}, which collapses an unlowered {@code LOW} to
 * {@code NONE} because it measures the listing's displayed level): the baseline distinguishes "a LOW finding exists"
 * from "no finding". A {@code LOW} lowered as a common word is {@code INFO} in both.
 */
class BaselineSyntheticFindingsTest {

    private static final Path ROOT = Path.of("..");
    private static final Path OUT = Path.of("target");
    private static final Set<String> SET_WORDS = Set.of("shirt", "mug", "love", "mom", "family", "garden", "coffee",
            "river", "summer", "wonder");
    private static final List<CatalogMark> SET_MARKS = List.of(
            mark("zorvex", 25), mark("harborline", 25), mark("blue harbor", 25),
            mark("shirt", 25), mark("mug", 21), mark("love", 25), mark("mom", 25), mark("family", 25),
            mark("garden", 30), mark("coffee", 30), mark("river", 41), mark("summer", 11), mark("wonder", 16));

    /** The 15 columns of the step-4 labelled TSV; must match {@code scripts/baseline-measure.py}. */
    private static final List<String> LABELLED_HEADER = List.of("listing_id", "sku", "marketplace", "field",
            "matched_text", "mark", "serial", "source", "risk_level", "ruleset_version", "catalog_version",
            "stratum", "verdict", "labeler", "note");
    /** The 10 columns of the findings TSV; must match {@code scripts/baseline-measure.py}. */
    private static final List<String> FINDINGS_HEADER = List.of("listing_id", "field", "matched_text", "mark",
            "serial", "source", "variant", "level", "ruleset_version", "catalog_version");

    private static final String OFF_RULESET = "trademark-risk-2026-11b";
    private static final String ON_RULESET = "trademark-risk-2026-12c";

    /** Noise off: the shipped ruleset, with no {@code noise_reduction} section, loaded as-is. */
    private final TrademarkRuleset off = TrademarkRulesetLoader.loadClasspath(TestRulesets.SHIPPED);
    /** Noise on: the latest ruleset on main, with the invented common-word list. */
    private final TrademarkRuleset on = withWords(ProductTypeWordTest.SHIPPED, SET_WORDS);

    private static CatalogMark mark(String name, Integer... classes) {
        return new CatalogMark(name, name, List.of(classes), null, false);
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
                           String source, String catalogVersion, String level, List<AdjustmentReason> adjustments) {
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
                evidence.riskAdjustments().stream().map(RiskAdjustment::reason).toList());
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

    /** The listing's displayed level, exactly as {@link Fp1MeasureTest} computes it, for the expected check. */
    private static String listingLevel(TrademarkResult result) {
        String found = "NONE";
        for (TrademarkFinding finding : result.findings()) {
            String level = finding.risk().name();
            if (finding.risk() == RiskLevel.LOW) {
                boolean lowered = finding.evidence().riskAdjustments().stream().anyMatch(a -> a.reason() == AdjustmentReason.COMMON_WORD
                        || a.reason() == AdjustmentReason.OUTSIDE_PRODUCT_CLASSES);
                level = lowered ? "INFO" : "NONE";
            }
            if (rank(level) > rank(found)) {
                found = level;
            }
        }
        return found;
    }

    private static int rank(String level) {
        return List.of("NONE", "INFO", "LOW", "MEDIUM", "HIGH").indexOf(level);
    }

    /** The step-4 stratum of a finding, from the noise-on scan (or the noise-off scan when noise-on removed it). */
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

    @Test
    void writeSyntheticBaselineInputs() throws IOException {
        TrademarkScanner offScanner = new TrademarkScanner(off, new InMemoryTrademarkCatalog("invented", SET_MARKS));
        TrademarkScanner onScanner = new TrademarkScanner(on, new InMemoryTrademarkCatalog("invented", SET_MARKS));
        Map<String, Finding> offByKey = new TreeMap<>();
        Map<String, Finding> onByKey = new TreeMap<>();
        Map<String, String> verdictByListing = new LinkedHashMap<>();
        Map<String, String> marketplaceByListing = new LinkedHashMap<>();
        List<String> wrong = new ArrayList<>();
        for (String line : Files.readAllLines(ROOT.resolve("eval/listing/trademark/fp1.tsv"), StandardCharsets.UTF_8).stream().skip(1).toList()) {
            String[] c = line.split("\t", -1);
            String listingId = "fp1-" + c[0];
            TrademarkCheckInput input = new TrademarkCheckInput(dash(c[3]), List.of(), List.of(), null, dash(c[4]), dash(c[5]), null, null);
            Set<Integer> project = dash(c[7]) == null ? Set.of()
                    : java.util.Arrays.stream(c[7].split(",")).map(Integer::valueOf).collect(java.util.stream.Collectors.toSet());
            Watchlist watchlist = dash(c[8]) == null ? Watchlist.EMPTY : new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                    List.of(new WatchlistEntry("w", c[8], List.of(), List.of(), null, null,
                            dash(c[9]) == null ? List.of() : List.of(dash(c[9]).split(";")),
                            WatchlistEntry.MatchKind.of(dash(c[10])))));
            Watchlist offWatchlist = dash(c[8]) == null ? Watchlist.EMPTY
                    : new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                            List.of(new WatchlistEntry("w", c[8], List.of(), List.of(), null, null)));
            ListingClasses classes = ListingClasses.resolve(on.noise(), c[2], dash(c[6]), project).orElse(null);
            TrademarkResult offResult = offScanner.scan(input, offWatchlist, null);
            TrademarkResult onResult = onScanner.scan(input, watchlist, classes);
            for (TrademarkFinding finding : offResult.findings()) {
                if (finding.evidence().matchedMark() == null && finding.evidence().watchlist() == null) {
                    continue;
                }
                Finding found = of(listingId, finding);
                offByKey.put(found.key(), found);
            }
            for (TrademarkFinding finding : onResult.findings()) {
                if (finding.evidence().matchedMark() == null && finding.evidence().watchlist() == null) {
                    continue;
                }
                Finding found = of(listingId, finding);
                onByKey.put(found.key(), found);
            }
            verdictByListing.put(listingId, c[1]);
            marketplaceByListing.put(listingId, c[2]);
            if (!listingLevel(onResult).equals(c[11])) {
                wrong.add(c[0] + ": " + listingLevel(onResult) + " instead of " + c[11]);
            }
        }
        assertThat(wrong).isEmpty();
        assertThat(offByKey.keySet()).containsAll(onByKey.keySet());
        // 28 cases minus the three the scanner never finds (spaced letters, "moment", "muggy").
        assertThat(offByKey).hasSize(25);

        List<String> labelled = new ArrayList<>();
        labelled.add(String.join("\t", LABELLED_HEADER));
        List<String> findings = new ArrayList<>();
        findings.add(String.join("\t", FINDINGS_HEADER));
        for (String key : offByKey.keySet()) {
            Finding offFinding = offByKey.get(key);
            Finding onFinding = onByKey.get(key);
            Finding forStratum = onFinding == null ? offFinding : onFinding;
            String riskLevel = "INFO".equals(offFinding.level()) ? "LOW" : offFinding.level();
            labelled.add(String.join("\t",
                    cell(offFinding.listingId()), cell(offFinding.listingId()), cell(marketplaceByListing.get(offFinding.listingId())),
                    cell(offFinding.field()), cell(offFinding.matchedText()), cell(offFinding.mark()), cell(offFinding.serial()),
                    cell(offFinding.source()), riskLevel, OFF_RULESET, cell(offFinding.catalogVersion()),
                    stratum(forStratum), verdictByListing.get(offFinding.listingId()), "baseline-fixture", ""));
            findings.add(String.join("\t",
                    cell(offFinding.listingId()), cell(offFinding.field()), cell(offFinding.matchedText()),
                    cell(offFinding.mark()), cell(offFinding.serial()), cell(offFinding.source()),
                    "noise-off", offFinding.level(), OFF_RULESET, cell(offFinding.catalogVersion())));
            findings.add(String.join("\t",
                    cell(offFinding.listingId()), cell(offFinding.field()), cell(offFinding.matchedText()),
                    cell(offFinding.mark()), cell(offFinding.serial()), cell(offFinding.source()),
                    "noise-on", onFinding == null ? "NONE" : onFinding.level(), ON_RULESET,
                    cell(forStratum.catalogVersion())));
        }
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("baseline-labelled-synthetic.tsv"), String.join("\n", labelled) + "\n", StandardCharsets.UTF_8);
        Files.writeString(OUT.resolve("baseline-findings-synthetic.tsv"), String.join("\n", findings) + "\n", StandardCharsets.UTF_8);
    }
}
