package com.thanhdatpb.listingguard.trademark;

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

/**
 * Two rulesets that differ by the rule {@code famous_name} on the labelled sets, with the same words and the same register (ADR-115, ADR-122): the tables of a report,
 * what moved, and the time of a scan. The registers are those of {@link GoldenSets} and one without a mark. The held-out sets appear with their totals only.
 */
final class LevelComparison {

    /** One set with one register, read in the listing fields or in the printed text. */
    record Block(String register, String file, String text, List<Pair> pairs) {

        boolean open() {
            return GoldenSets.OPEN.contains(file);
        }

        /** The rows with this label that rise to the level, in points of the rows with the label. */
        double risen(String label, String level) {
            List<Pair> of = pairs.stream().filter(pair -> pair.row().expected().equals(label)).toList();
            long risen = of.stream().filter(pair -> pair.after().equals(level) && GoldenSets.lower(pair.before(), pair.after())).count();
            return of.isEmpty() ? 0 : 100.0 * risen / of.size();
        }

        boolean falls() {
            return pairs.stream().anyMatch(pair -> GoldenSets.lower(pair.after(), pair.before()));
        }

        String name() {
            return register + " " + file + " " + text;
        }
    }

    private final String before;
    private final String after;
    private final List<Block> blocks = new ArrayList<>();
    private final StringBuilder names = new StringBuilder();

    /** @param before the resource of the older ruleset */
    LevelComparison(String before, String after) {
        this(before, after, false);
    }

    /** @param together also reads the fields and the printed text of a row as one listing, as the workspace does (ADR-129): each stands beside the other */
    LevelComparison(String before, String after, boolean together) {
        this.before = before;
        this.after = after;
        Map<String, TrademarkCatalog> registers = new LinkedHashMap<>();
        registers.put("empty", new InMemoryTrademarkCatalog("empty", List.of()));
        registers.putAll(GoldenSets.registers());
        List<String> files = new ArrayList<>(GoldenSets.OPEN);
        files.addAll(GoldenSets.HELD_OUT);
        registers.forEach((register, catalog) -> {
            TrademarkScanner older = new TrademarkScanner(GoldenSets.ruleset(before), catalog);
            TrademarkScanner newer = new TrademarkScanner(GoldenSets.ruleset(after), catalog);
            for (String file : files) {
                List<Row> rows = GoldenSets.read(file);
                compare(register, file, "fields", rows, row -> older.scan(row.listing()), row -> newer.scan(row.listing()));
                List<Row> printed = rows.stream().filter(row -> !row.imageText().isBlank()).toList();
                if (!printed.isEmpty()) {
                    compare(register, file, "printed", printed, row -> older.scanPrinted(row.printed(), Watchlist.EMPTY), row -> newer.scanPrinted(row.printed(), Watchlist.EMPTY));
                    if (together) {
                        compare(register, file, "fields, with the printed text", printed, row -> fields(older, row), row -> fields(newer, row));
                        compare(register, file, "printed, with the fields", printed, row -> older.scanPrinted(row.printed(), Watchlist.EMPTY, row.texts()),
                                row -> newer.scanPrinted(row.printed(), Watchlist.EMPTY, row.texts()));
                    }
                }
            }
        });
    }

    private static TrademarkResult fields(TrademarkScanner scanner, Row row) {
        return scanner.scan(row.listing(), Watchlist.EMPTY, null, scanner.cuesIn(row.imageText()));
    }

    List<Block> blocks() {
        return blocks;
    }

    private void compare(String register, String file, String text, List<Row> rows, Function<Row, TrademarkResult> older, Function<Row, TrademarkResult> newer) {
        List<Pair> pairs = rows.parallelStream().map(row -> new Pair(row, GoldenSets.level(older.apply(row)), GoldenSets.level(newer.apply(row)))).toList();
        blocks.add(new Block(register, file, text, pairs));
        if (!register.equals("empty") || !GoldenSets.OPEN.contains(file) || file.startsWith("must-catch")) {
            return;
        }
        for (Pair pair : pairs) {
            if (!pair.before().equals(pair.after())) {
                names.append("| ").append(pair.row().id()).append(" | ").append(text).append(" | ").append(pair.row().expected()).append(" | ").append(pair.after()).append(" | ")
                        .append(newer.apply(pair.row()).findings().stream().filter(finding -> finding.ruleId().equals(RuleIds.FAMOUS_NAME))
                                .map(finding -> finding.evidence().matchedMark() + " (" + finding.risk() + ")").distinct().collect(Collectors.joining(", "))).append(" |\n");
            }
        }
    }

    void write(Path out) throws IOException {
        write(out, "");
    }

    /** @param first what stands before the tables of the levels */
    void write(Path out, String first) throws IOException {
        StringBuilder report = new StringBuilder(first);
        String register = "";
        for (Block block : blocks) {
            if (!block.register().equals(register)) {
                register = block.register();
                report.append("\n### Register `").append(register).append("`\n\n").append(GoldenSets.TABLE_HEAD);
            }
            GoldenSets.table(report, block.file(), block.text(), block.pairs());
        }
        report.append("\n### Names behind the changes (register `empty`, the open sets)\n\n| Record | Text | Label | After | Names |\n| --- | --- | --- | --- | --- |\n").append(names);
        report.append("\n### Time of one scan of 2,000 words with an empty catalog, median of 40\n\n| Ruleset | Time |\n| --- | --- |\n");
        for (String ruleset : List.of(before, after)) {
            report.append(String.format(Locale.ROOT, "| `%s` | %.1f ms |%n", GoldenSets.ruleset(ruleset).version(), medianMillis(ruleset)));
        }
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);
    }

    /** Words of the committed list with a well-known name now and then, as a long description has them. */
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
}
