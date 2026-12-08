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
import org.junit.jupiter.api.Test;

/**
 * The measurement of FP-1 (ADR-088) on what the repository holds: the labelled set
 * {@code eval/listing/trademark/fp1.tsv} with the invented catalog below. Everything is invented. The report is
 * written to {@code target/fp1-measure.md}.
 *
 * <p>Before is the ruleset main serves as the noise variant ({@code trademark-risk-2026-12b}) with the watchlist as main
 * knows it (no safe contexts); after is the new {@code trademark-risk-2026-12c} with the safe contexts of the set. Both
 * run with the same invented common-word list, so the difference is the change, not the list. The hard gate: a real-risk
 * case caught before (HIGH or MEDIUM) is still caught after.
 */
class Fp1MeasureTest {

    private static final Path ROOT = Path.of("..");
    private static final Set<String> SET_WORDS = Set.of("shirt", "mug", "love", "mom", "family", "garden", "coffee",
            "river", "summer", "wonder");
    private static final List<CatalogMark> SET_MARKS = List.of(
            mark("zorvex", 25), mark("harborline", 25), mark("blue harbor", 25),
            mark("shirt", 25), mark("mug", 21), mark("love", 25), mark("mom", 25), mark("family", 25),
            mark("garden", 30), mark("coffee", 30), mark("river", 41), mark("summer", 11), mark("wonder", 16));

    private final TrademarkRuleset before = withWords(NoiseReductionTest.SHIPPED, SET_WORDS);
    private final TrademarkRuleset after = withWords(ProductTypeWordTest.SHIPPED, SET_WORDS);

    private static CatalogMark mark(String name, Integer... classes) {
        return new CatalogMark(name, name, List.of(classes), null, false);
    }

    private static TrademarkRuleset withWords(String ruleset, Set<String> words) {
        String text = TestRulesets.text(ruleset);
        String pinned = TrademarkRulesetLoader.parse(text).noise().listSha256();
        return TrademarkRulesetLoader.parse(text.replace(pinned, NoiseReduction.sha256Of(words))).withCommonWords(words);
    }

    /** The level a listing ends with in the workspace: its most severe finding, INFO being a LOW that its classes made. */
    private static String level(TrademarkResult result) {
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
        return List.of("NONE", "INFO", "MEDIUM", "HIGH").indexOf(level);
    }

    /** A warning the seller still sees: HIGH or MEDIUM. */
    private static boolean caught(String level) {
        return rank(level) >= rank("MEDIUM");
    }

    private static final class Tally {
        private final int[] before = new int[4];
        private final int[] after = new int[4];
        private int changed;
        private int listings;

        void add(String was, String is) {
            listings++;
            before[rank(was)]++;
            after[rank(is)]++;
            changed += was.equals(is) ? 0 : 1;
        }

        String row(String name) {
            return "| " + name + " | " + listings + " | " + before[3] + " / " + before[2] + " / " + before[1] + " / " + before[0] + " | " + after[3] + " / "
                    + after[2] + " / " + after[1] + " / " + after[0] + " | " + changed + " |";
        }

        int caughtBefore() {
            return before[3] + before[2];
        }

        int caughtAfter() {
            return after[3] + after[2];
        }
    }

    private static String dash(String value) {
        return "-".equals(value) ? null : value;
    }

    @Test
    void measureAndHoldTheLabelledSet() throws IOException {
        List<String> rows = new ArrayList<>();
        Map<String, Tally> byGroup = new LinkedHashMap<>();
        TrademarkScanner old = new TrademarkScanner(before, new InMemoryTrademarkCatalog("invented", SET_MARKS));
        TrademarkScanner now = new TrademarkScanner(after, new InMemoryTrademarkCatalog("invented", SET_MARKS));
        List<String> wrong = new ArrayList<>();
        List<String> lost = new ArrayList<>();
        for (String line : Files.readAllLines(ROOT.resolve("eval/listing/trademark/fp1.tsv"), StandardCharsets.UTF_8).stream().skip(1).toList()) {
            String[] c = line.split("\\t", -1);
            TrademarkCheckInput input = new TrademarkCheckInput(dash(c[3]), List.of(), List.of(), null, dash(c[4]), dash(c[5]), null, null);
            Set<Integer> project = dash(c[7]) == null ? Set.of()
                    : java.util.Arrays.stream(c[7].split(",")).map(Integer::valueOf).collect(java.util.stream.Collectors.toSet());
            Watchlist watchlist = dash(c[8]) == null ? Watchlist.EMPTY : new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                    List.of(new WatchlistEntry("w", c[8], List.of(), List.of(), null, null,
                            dash(c[9]) == null ? List.of() : List.of(dash(c[9]).split(";")),
                            WatchlistEntry.MatchKind.of(dash(c[10])))));
            // Before: the same entry as main knows it, without safe contexts (V85 did not exist).
            Watchlist beforeWatchlist = dash(c[8]) == null ? Watchlist.EMPTY
                    : new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                            List.of(new WatchlistEntry("w", c[8], List.of(), List.of(), null, null)));
            ListingClasses classes = ListingClasses.resolve(after.noise(), c[2], dash(c[6]), project).orElse(null);
            String was = level(old.scan(input, beforeWatchlist, classes));
            String is = level(now.scan(input, watchlist, classes));
            byGroup.computeIfAbsent(c[1], group -> new Tally()).add(was, is);
            rows.add("| " + c[0] + " | " + c[1] + " | " + was + " | " + is + " |");
            if (!is.equals(c[11])) {
                wrong.add(c[0] + ": " + is + " instead of " + c[11]);
            }
            if (c[1].equals("REAL_RISK") && caught(was) && !caught(is)) {
                lost.add(c[0] + ": " + was + " -> " + is);
            }
        }
        assertThat(wrong).isEmpty();
        assertThat(lost).as("a real risk caught before must still be caught after").isEmpty();

        Tally risk = byGroup.get("REAL_RISK");
        Tally harmless = byGroup.get("HARMLESS");
        StringBuilder report = new StringBuilder("Danh sách từ: bộ thay thế " + SET_WORDS.size() + " từ của bộ nhãn (FP-1)\n\n")
                .append("| Tập | Ca | Trước: HIGH / MEDIUM / INFO / không | Sau: HIGH / MEDIUM / INFO / không | Đổi mức |\n| --- | --- | --- | --- | --- |\n");
        byGroup.forEach((group, tally) -> report.append(tally.row(group)).append('\n'));
        report.append("\nRecall nhóm rủi ro thật (HIGH hoặc MEDIUM): trước ")
                .append(risk.caughtBefore()).append('/').append(risk.listings)
                .append(", sau ").append(risk.caughtAfter()).append('/').append(risk.listings)
                .append("\nVô hại còn ở HIGH: trước ")
                .append(harmless.before[3]).append('/').append(harmless.listings)
                .append(", sau ").append(harmless.after[3]).append('/').append(harmless.listings)
                .append("\n\n| Ca | Nhóm | Trước | Sau |\n| --- | --- | --- | --- |\n");
        rows.forEach(row -> report.append(row).append('\n'));
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/fp1-measure.md"), report.toString());
    }
}
