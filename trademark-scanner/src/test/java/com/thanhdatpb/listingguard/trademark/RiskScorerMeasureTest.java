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
import org.junit.jupiter.api.Test;

/**
 * The shadow measurement of step 6 (ADR-092 §7) on what the repository holds: the labelled set
 * {@code eval/listing/trademark/fp1.tsv} with the invented catalog below. Everything is invented.
 *
 * <p>Before is the ruleset main serves as the noise variant ({@code trademark-risk-2026-12c}) with the scorer
 * off; after is the same scan with {@code trademark-risk-2026-12d} and the scorer on. The catalog, the
 * watchlists (with safe contexts) and the common-word list are the same for both, so the difference is the
 * scorer, not the data. The catalog below gives the scorer something to read: the real-risk marks are strong
 * and unique (one live serial, one owner, not a dictionary word) and the harmless words are crowded common
 * words (dozens of serials, many owners, dictionary words). The report is written to
 * {@code target/risk-scorer-shadow-measure.md}.
 *
 * <p>The hard gates (ADR-092 §7, read on this synthetic set, not on real listings): a real-risk case caught
 * before (HIGH or MEDIUM) is still caught after; no REAL_RISK proposed level is below MEDIUM; a watchlist or
 * brand case still proposes HIGH. The release gate itself is measured on the locked test split of step 4, not
 * here — this test shows the direction on the synthetic set.
 */
class RiskScorerMeasureTest {

    private static final Path ROOT = Path.of("..");
    private static final Set<String> SET_WORDS = Set.of("shirt", "mug", "love", "mom", "family", "garden", "coffee",
            "river", "summer", "wonder");
    private static final List<CatalogMark> SET_MARKS = List.of(
            mark("zorvex", 1, 1, false, 25), mark("harborline", 1, 1, false, 25),
            mark("blue harbor", 1, 1, false, 25),
            mark("shirt", 47, 12, true, 25), mark("mug", 38, 9, true, 21), mark("love", 52, 15, true, 25),
            mark("mom", 41, 11, true, 25), mark("family", 44, 10, true, 25), mark("garden", 35, 8, true, 30),
            mark("coffee", 48, 13, true, 30), mark("river", 33, 7, true, 41), mark("summer", 29, 6, true, 11),
            mark("wonder", 31, 9, true, 16));

    private static final String BASELINE_RULESET = "rulesets/trademark-risk-2026-12c.yaml";
    private static final String SHADOW_RULESET = "rulesets/trademark-risk-2026-12d.yaml";

    /** The shadow listing level each fp1 case proposes, hand-computed from the weights of 12d. */
    private static final Map<String, String> EXPECTED_SHADOW = Map.ofEntries(
            Map.entry("risk-case", "HIGH"), Map.entry("risk-lower", "HIGH"), Map.entry("risk-plural", "MEDIUM"),
            Map.entry("risk-possessive", "MEDIUM"), Map.entry("risk-spaced", "NONE"), Map.entry("risk-leet", "HIGH"),
            Map.entry("risk-homoglyph", "HIGH"), Map.entry("risk-hashtag", "HIGH"), Map.entry("risk-phrase", "HIGH"),
            Map.entry("risk-phrase-case", "HIGH"), Map.entry("risk-watchlist", "HIGH"), Map.entry("risk-brand", "HIGH"),
            Map.entry("risk-safe-outside", "HIGH"),
            Map.entry("safe-shirt", "INFO"), Map.entry("safe-mug", "INFO"), Map.entry("safe-love", "INFO"),
            Map.entry("safe-mom", "INFO"), Map.entry("safe-family", "INFO"), Map.entry("safe-garden", "INFO"),
            Map.entry("safe-coffee", "INFO"), Map.entry("safe-river", "INFO"), Map.entry("safe-short-moment", "NONE"),
            Map.entry("safe-short-muggy", "NONE"), Map.entry("safe-watchlist", "HIGH"), Map.entry("safe-brand", "HIGH"),
            Map.entry("safe-context-word", "NONE"), Map.entry("safe-context-substring", "NONE"),
            Map.entry("safe-context-absent", "HIGH"));

    private final TrademarkRuleset before = withWords(BASELINE_RULESET, SET_WORDS);
    private final TrademarkRuleset after = withWords(SHADOW_RULESET, SET_WORDS);
    private final RiskScorer scorer = new RiskScorer(after.riskScorer(), null);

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

    /** The level a listing ends with in the workspace, exactly as {@link Fp1MeasureTest} computes it. */
    private static String level(TrademarkResult result) {
        String found = "NONE";
        for (TrademarkFinding finding : result.findings()) {
            String level = findingLevel(finding);
            if (rank(level) > rank(found)) {
                found = level;
            }
        }
        return found;
    }

    /** The displayed level of one finding: a LOW the ruleset lowered shows as INFO, any other LOW as none. */
    private static String findingLevel(TrademarkFinding finding) {
        String level = finding.risk().name();
        if (finding.risk() == RiskLevel.LOW) {
            boolean lowered = finding.evidence().riskAdjustments().stream().anyMatch(a -> a.reason() == AdjustmentReason.COMMON_WORD
                    || a.reason() == AdjustmentReason.OUTSIDE_PRODUCT_CLASSES);
            level = lowered ? "INFO" : "NONE";
        }
        return level;
    }

    /**
     * The level a listing would end with if the proposed levels were turned on: each finding at its proposed
     * level, a proposed LOW that the ruleset already lowered shown as INFO (the same display rule as
     * {@link #findingLevel}), an unscored finding (watchlist) at its reported level.
     */
    private static String shadowLevel(TrademarkResult result) {
        String found = "NONE";
        for (TrademarkFinding finding : result.findings()) {
            String level;
            if (finding.evidence().proposedLevel() == null) {
                level = findingLevel(finding);
            } else if (finding.evidence().proposedLevel() == RiskScore.Level.LOW
                    && !finding.evidence().riskAdjustments().isEmpty()) {
                level = "INFO";
            } else {
                level = finding.evidence().proposedLevel().name();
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

    /** A warning the seller still sees: HIGH or MEDIUM. */
    private static boolean caught(String level) {
        return rank(level) >= rank("MEDIUM");
    }

    private static final class Tally {
        private final int[] before = new int[5];
        private final int[] after = new int[5];
        private int changed;
        private int listings;

        void add(String was, String is) {
            listings++;
            before[rank(was)]++;
            after[rank(is)]++;
            changed += was.equals(is) ? 0 : 1;
        }

        String row(String name) {
            return "| " + name + " | " + listings + " | " + before[4] + " / " + before[3] + " / " + before[2] + " / "
                    + before[1] + " / " + before[0] + " | " + after[4] + " / " + after[3] + " / " + after[2] + " / "
                    + after[1] + " / " + after[0] + " | " + changed + " |";
        }

        int caughtBefore() {
            return before[4] + before[3];
        }

        int caughtAfter() {
            return after[4] + after[3];
        }
    }

    @Test
    void measureShadowAndHoldTheGates() throws IOException {
        TrademarkScanner old = new TrademarkScanner(before, new InMemoryTrademarkCatalog("invented", SET_MARKS));
        TrademarkScanner now = new TrademarkScanner(after, new InMemoryTrademarkCatalog("invented", SET_MARKS), scorer);
        List<String> rows = new ArrayList<>();
        Map<String, Tally> byGroup = new LinkedHashMap<>();
        List<String> wrong = new ArrayList<>();
        List<String> lost = new ArrayList<>();
        List<String> belowMedium = new ArrayList<>();
        List<String> floorBroken = new ArrayList<>();
        for (String line : Files.readAllLines(ROOT.resolve("eval/listing/trademark/fp1.tsv"), StandardCharsets.UTF_8).stream().skip(1).toList()) {
            String[] c = line.split("\\t", -1);
            TrademarkCheckInput input = new TrademarkCheckInput(dash(c[3]), List.of(), List.of(), null, dash(c[4]), dash(c[5]), null, null);
            Set<Integer> project = dash(c[7]) == null ? Set.of()
                    : java.util.Arrays.stream(c[7].split(",")).map(Integer::valueOf).collect(java.util.stream.Collectors.toSet());
            Watchlist watchlist = dash(c[8]) == null ? Watchlist.EMPTY : new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                    List.of(new WatchlistEntry("w", c[8], List.of(), List.of(), null, null,
                            dash(c[9]) == null ? List.of() : List.of(dash(c[9]).split(";")),
                            WatchlistEntry.MatchKind.of(dash(c[10])))));
            ListingClasses classes = ListingClasses.resolve(after.noise(), c[2], dash(c[6]), project).orElse(null);
            TrademarkResult beforeResult = old.scan(input, watchlist, classes);
            TrademarkResult afterResult = now.scan(input, watchlist, classes);
            String was = level(beforeResult);
            String is = shadowLevel(afterResult);
            byGroup.computeIfAbsent(c[1], group -> new Tally()).add(was, is);
            rows.add("| " + c[0] + " | " + c[1] + " | " + was + " | " + is + " |");
            if (!is.equals(EXPECTED_SHADOW.get(c[0]))) {
                wrong.add(c[0] + ": " + is + " instead of " + EXPECTED_SHADOW.get(c[0]));
            }
            if (c[1].equals("REAL_RISK") && caught(was) && !caught(is)) {
                lost.add(c[0] + ": " + was + " -> " + is);
            }
            for (TrademarkFinding finding : afterResult.findings()) {
                if (finding.evidence().proposedLevel() != null && c[1].equals("REAL_RISK")
                        && rank(finding.evidence().proposedLevel().name()) < rank("MEDIUM")) {
                    belowMedium.add(c[0] + ": proposed " + finding.evidence().proposedLevel());
                }
            }
            if ((c[0].equals("risk-watchlist") || c[0].equals("risk-brand") || c[0].equals("safe-watchlist")
                    || c[0].equals("safe-brand")) && !is.equals("HIGH")) {
                floorBroken.add(c[0] + ": " + is);
            }
            // the reported level never moves in shadow mode: the 12d scan reports what 12c reports
            assertThat(level(afterResult)).isEqualTo(was);
        }
        assertThat(wrong).isEmpty();
        assertThat(lost).as("a real risk caught before must still be caught after").isEmpty();
        assertThat(belowMedium).as("no REAL_RISK row may propose below MEDIUM (ADR-092 §7 gate 3)").isEmpty();
        assertThat(floorBroken).as("watchlist and brand/shop_name never lower").isEmpty();

        Tally risk = byGroup.get("REAL_RISK");
        Tally harmless = byGroup.get("HARMLESS");
        StringBuilder report = new StringBuilder("Synthetic only: the fp1 set with the invented catalog of this test "
                + "(strong unique marks vs crowded common words). Not a measurement of the service.\n\n")
                .append("| Tập | Ca | Trước (12c): HIGH / MEDIUM / LOW / INFO / không | Sau (đề xuất): HIGH / MEDIUM / LOW / INFO / không | Đổi mức |\n| --- | --- | --- | --- | --- |\n");
        byGroup.forEach((group, tally) -> report.append(tally.row(group)).append('\n'));
        report.append("\nRecall nhóm rủi ro thật (HIGH hoặc MEDIUM): trước ")
                .append(risk.caughtBefore()).append('/').append(risk.listings)
                .append(", sau ").append(risk.caughtAfter()).append('/').append(risk.listings)
                .append("\nVô hại còn ở HIGH hoặc MEDIUM: trước ")
                .append(harmless.caughtBefore()).append('/').append(harmless.listings)
                .append(", sau ").append(harmless.caughtAfter()).append('/').append(harmless.listings)
                .append("\n\n| Ca | Nhóm | Trước | Sau (đề xuất) |\n| --- | --- | --- | --- |\n");
        rows.forEach(row -> report.append(row).append('\n'));
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/risk-scorer-shadow-measure.md"), report.toString());
    }
}
