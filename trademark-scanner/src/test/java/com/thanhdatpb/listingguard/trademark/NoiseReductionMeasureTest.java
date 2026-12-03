package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * The measurement of ADR-082 §1.5 on what the repository holds: the labelled set {@code eval/listing/trademark/noise.tsv} and the demo listings with the DEMO
 * catalog. Everything is invented. Without {@code -Dlg.common.words=<file>} the common words are the few the labelled set needs; with it, the real list (which
 * must be the one the ruleset names). The report is written to {@code target/noise-measure.md}.
 */
class NoiseReductionMeasureTest {

    private static final Path ROOT = Path.of("..");
    private static final Set<String> SET_WORDS = new TreeSet<>(List.of("coffee", "family", "garden", "river", "summer", "wonder"));
    private static final List<CatalogMark> SET_MARKS = List.of(mark("garden", 30), mark("coffee", 30), mark("river", 41), mark("summer", 11),
            mark("family", 25), mark("wonder", 16), mark("zorvex", 30), mark("harborline", 30), mark("garden summer", 30));

    private final TrademarkRuleset before = TrademarkRulesetLoader.loadClasspath(TestRulesets.SHIPPED);
    private final TrademarkRuleset after;
    private final String list;

    NoiseReductionMeasureTest() throws IOException {
        String text = TestRulesets.text(NoiseReductionTest.SHIPPED);
        TrademarkRuleset shipped = TrademarkRulesetLoader.parse(text);
        String file = System.getProperty("lg.common.words", "");
        if (file.isBlank()) {
            after = TrademarkRulesetLoader.parse(text.replace(shipped.noise().listSha256(), NoiseReduction.sha256Of(SET_WORDS))).withCommonWords(SET_WORDS);
            list = "bộ thay thế " + SET_WORDS.size() + " từ của bộ nhãn";
        } else {
            Set<String> words = new LinkedHashSet<>(Files.readAllLines(Path.of(file), StandardCharsets.US_ASCII));
            after = shipped.withCommonWords(words);
            list = shipped.noise().listVersion() + " (" + words.size() + " từ, SHA-256 " + shipped.noise().listSha256() + ")";
        }
    }

    private static CatalogMark mark(String name, Integer... classes) {
        return new CatalogMark(name, name, List.of(classes), null, false);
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
    }

    private static String dash(String value) {
        return "-".equals(value) ? null : value;
    }

    @Test
    void measureAndHoldTheLabelledSet() throws IOException {
        List<String> rows = new ArrayList<>();
        Map<String, Tally> byUse = new java.util.LinkedHashMap<>();
        TrademarkScanner old = new TrademarkScanner(before, new InMemoryTrademarkCatalog("invented", SET_MARKS));
        TrademarkScanner now = new TrademarkScanner(after, new InMemoryTrademarkCatalog("invented", SET_MARKS));
        List<String> wrong = new ArrayList<>();
        for (String line : Files.readAllLines(ROOT.resolve("eval/listing/trademark/noise.tsv"), StandardCharsets.UTF_8).stream().skip(1).toList()) {
            String[] c = line.split("\t", -1);
            TrademarkCheckInput input = new TrademarkCheckInput(dash(c[3]), List.of(), List.of(), null, dash(c[4]), dash(c[5]), null, null);
            Set<Integer> project = dash(c[7]) == null ? Set.of()
                    : java.util.Arrays.stream(c[7].split(",")).map(Integer::valueOf).collect(java.util.stream.Collectors.toSet());
            Watchlist watchlist = dash(c[8]) == null ? Watchlist.EMPTY : new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                    List.of(new WatchlistEntry("w", c[8], List.of(), List.of(), null, null)));
            ListingClasses classes = ListingClasses.resolve(after.noise(), c[2], dash(c[6]), project).orElse(null);
            String was = level(old.scan(input, watchlist));
            String is = level(now.scan(input, watchlist, classes));
            byUse.computeIfAbsent(c[1], use -> new Tally()).add(was, is);
            rows.add("| " + c[0] + " | " + c[1] + " | " + was + " | " + is + " |");
            if (!is.equals(c[9])) {
                wrong.add(c[0] + ": " + is + " instead of " + c[9]);
            }
            if (c[1].equals("BRAND_USE")) {
                assertThat(is).as("%s: a use as a brand never ends as information", c[0]).isIn("HIGH", "MEDIUM");
            }
        }
        assertThat(wrong).isEmpty();

        List<CatalogMark> demo = new ArrayList<>();
        ObjectMapper json = new ObjectMapper();
        for (String line : Files.readAllLines(ROOT.resolve("catalogs/demo/raw/DEMO-fictional-marks.jsonl"), StandardCharsets.UTF_8)) {
            JsonNode node = json.readTree(line);
            if (!node.path("status").asText().equals("CANCELLED")) {
                List<Integer> classes = new ArrayList<>();
                node.path("nice_classes").forEach(n -> classes.add(n.asInt()));
                demo.add(new CatalogMark(new TextNormalizer(before.normalization()).normalizeMark(node.path("mark").asText()),
                        node.path("mark").asText(), classes, null, false));
            }
        }
        TrademarkScanner demoOld = new TrademarkScanner(before, new InMemoryTrademarkCatalog("demo", demo));
        TrademarkScanner demoNow = new TrademarkScanner(after, new InMemoryTrademarkCatalog("demo", demo));
        Map<String, String> assumed = Map.of("T-Shirt", "SHIRT", "Mug", "DRINKING_CUP", "Poster", "WALL_ART");
        Tally none = new Tally();
        Tally types = new Tally();
        Tally fallback = new Tally();
        for (String line : Files.readAllLines(ROOT.resolve("api/src/main/resources/demo/listings.csv"), StandardCharsets.UTF_8).stream().skip(1).toList()) {
            List<String> c = csv(line);
            TrademarkCheckInput input = new TrademarkCheckInput(c.get(2), List.of(), c.get(3), null, null, null);
            String was = level(demoOld.scan(input));
            String type = c.get(0).equals("AMAZON") ? assumed.get(c.get(4)) : null;
            none.add(was, level(demoNow.scan(input, Watchlist.EMPTY, null)));
            types.add(was, level(demoNow.scan(input, Watchlist.EMPTY, ListingClasses.resolve(after.noise(), c.get(0), type, Set.of()).orElse(null))));
            fallback.add(was, level(demoNow.scan(input, Watchlist.EMPTY, ListingClasses.resolve(after.noise(), c.get(0), type, Set.of(25)).orElse(null))));
        }

        StringBuilder report = new StringBuilder("Danh sách từ: ").append(list).append("\n\n")
                .append("| Tập | Listing | Trước: HIGH / MEDIUM / INFO / không | Sau: HIGH / MEDIUM / INFO / không | Đổi mức |\n| --- | --- | --- | --- | --- |\n");
        byUse.forEach((use, tally) -> report.append(tally.row("Bộ nhãn: " + use)).append('\n'));
        report.append(none.row("Demo, không có Nice Class")).append('\n').append(types.row("Demo, theo product type giả định (Amazon)")).append('\n')
                .append(fallback.row("Demo, thêm mặc định project 25")).append('\n')
                .append("\n| Ca | Loại | Trước | Sau |\n| --- | --- | --- | --- |\n");
        rows.forEach(row -> report.append(row).append('\n'));
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/noise-measure.md"), report.toString());
    }

    private static List<String> csv(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == ',' && !quoted) {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString());
        return cells;
    }
}
