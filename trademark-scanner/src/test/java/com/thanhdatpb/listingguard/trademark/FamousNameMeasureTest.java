package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.GoldenSets.Pair;
import com.thanhdatpb.listingguard.trademark.GoldenSets.Row;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The measurement of ADR-115: {@code trademark-risk-2026-12e} (before) against {@code trademark-risk-2026-12f} (after) on the labelled sets, with the same words and
 * the same register, so the difference is the rule {@code famous_name}. The gate: "Cần sửa ngay" on the rows labelled "Ổn" rises by at most two points in every set,
 * text and register, and no level falls. The report goes to {@code target/famous-names-measure.md}; the held-out sets appear with their totals only.
 */
class FamousNameMeasureTest {

    private static final Path OUT = Path.of("target", "famous-names-measure.md");
    private static final double MOST_POINTS = 2.0;

    @Test
    void measureAndHoldTheGate() throws IOException {
        StringBuilder report = new StringBuilder();
        StringBuilder names = new StringBuilder();
        List<String> gate = new ArrayList<>();
        List<String> lower = new ArrayList<>();
        Map<String, TrademarkCatalog> registers = new LinkedHashMap<>();
        registers.put("empty", new InMemoryTrademarkCatalog("empty", List.of()));
        registers.putAll(GoldenSets.registers());
        for (Map.Entry<String, TrademarkCatalog> register : registers.entrySet()) {
            TrademarkScanner before = new TrademarkScanner(GoldenSets.ruleset(PrintedTextTest.SHIPPED), register.getValue());
            TrademarkScanner after = new TrademarkScanner(GoldenSets.ruleset(FamousNameTest.SHIPPED), register.getValue());
            report.append("\n### Register `").append(register.getKey()).append("`\n\n").append(GoldenSets.TABLE_HEAD);
            List<String> files = new ArrayList<>(GoldenSets.OPEN);
            files.addAll(GoldenSets.HELD_OUT);
            for (String file : files) {
                List<Row> rows = GoldenSets.read(file);
                compare(report, names, gate, lower, register.getKey(), file, "fields", rows, row -> before.scan(row.listing()), row -> after.scan(row.listing()));
                List<Row> printed = rows.stream().filter(row -> !row.imageText().isBlank()).toList();
                if (!printed.isEmpty()) {
                    compare(report, names, gate, lower, register.getKey(), file, "printed", printed, row -> before.scanPrinted(row.printed(), Watchlist.EMPTY),
                            row -> after.scanPrinted(row.printed(), Watchlist.EMPTY));
                }
            }
        }
        report.append("\n### Names behind the changes (register `empty`, the open sets)\n\n| Record | Text | Label | After | Names |\n| --- | --- | --- | --- | --- |\n").append(names);
        report.append("\n### Time of one scan of 2,000 words with an empty catalog, median of 40\n\n| Ruleset | Time |\n| --- | --- |\n");
        for (String ruleset : List.of(PrintedTextTest.SHIPPED, FamousNameTest.SHIPPED)) {
            report.append(String.format(Locale.ROOT, "| `%s` | %.1f ms |%n", GoldenSets.ruleset(ruleset).version(), medianMillis(ruleset)));
        }
        Files.createDirectories(OUT.getParent());
        Files.writeString(OUT, report, StandardCharsets.UTF_8);

        assertThat(gate).as("sets where '%s' on rows labelled '%s' rises by more than %s points", GoldenSets.NOW, GoldenSets.OK, MOST_POINTS).isEmpty();
        assertThat(lower).as("rows that get a lower level").isEmpty();
    }

    /** Words of the committed list with a name of each group now and then, as a long description has them. */
    private static double medianMillis(String ruleset) {
        List<String> words = GoldenSets.ordinaryWords().stream().sorted().toList();
        Random random = new Random(115);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 2_000; i++) {
            text.append(i % 400 == 399 ? "Darth Vader" : i % 400 == 199 ? "Dallas Cowboys" : words.get(random.nextInt(words.size()))).append(' ');
        }
        TrademarkScanner scanner = new TrademarkScanner(GoldenSets.ruleset(ruleset), new InMemoryTrademarkCatalog("empty", List.of()));
        TrademarkCheckInput input = new TrademarkCheckInput("A made up shirt", List.of(), List.of(), text.toString(), null, null, null, null);
        List<Long> times = new ArrayList<>();
        for (int run = 0; run < 60; run++) {
            long start = System.nanoTime();
            scanner.scan(input);
            if (run >= 20) {
                times.add(System.nanoTime() - start);
            }
        }
        Collections.sort(times);
        return times.get(times.size() / 2) / 1e6;
    }

    private static void compare(StringBuilder report, StringBuilder names, List<String> gate, List<String> lower, String register, String file, String text, List<Row> rows,
                                Function<Row, TrademarkResult> before, Function<Row, TrademarkResult> after) {
        List<Pair> pairs = rows.parallelStream().map(row -> new Pair(row, GoldenSets.level(before.apply(row)), GoldenSets.level(after.apply(row)))).toList();
        GoldenSets.table(report, file, text, pairs);
        List<Pair> ok = pairs.stream().filter(pair -> pair.row().expected().equals(GoldenSets.OK)).toList();
        long was = ok.stream().filter(pair -> pair.before().equals(GoldenSets.NOW)).count();
        long is = ok.stream().filter(pair -> pair.after().equals(GoldenSets.NOW)).count();
        if (!ok.isEmpty() && 100.0 * (is - was) / ok.size() > MOST_POINTS) {
            gate.add(register + " " + file + " " + text + ": " + was + " to " + is + " of " + ok.size());
        }
        pairs.stream().filter(pair -> GoldenSets.lower(pair.after(), pair.before())).forEach(pair -> lower.add(register + " " + file + " " + text));
        if (register.equals("empty") && GoldenSets.OPEN.contains(file) && !file.startsWith("must-catch")) {
            for (Pair pair : pairs) {
                if (!pair.before().equals(pair.after())) {
                    names.append("| ").append(pair.row().id()).append(" | ").append(text).append(" | ").append(pair.row().expected()).append(" | ").append(pair.after()).append(" | ")
                            .append(after.apply(pair.row()).findings().stream().filter(finding -> finding.ruleId().equals(RuleIds.FAMOUS_NAME))
                                    .map(finding -> finding.evidence().matchedMark() + " (" + finding.risk() + ")").distinct().collect(Collectors.joining(", "))).append(" |\n");
                }
            }
        }
    }
}
