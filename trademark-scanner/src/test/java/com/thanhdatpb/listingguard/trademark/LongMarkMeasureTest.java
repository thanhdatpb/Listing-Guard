package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.GoldenSets.Row;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The measurement of ADR-114: {@code trademark-risk-2026-12c} (before) against {@code trademark-risk-2026-12e} (after) on the labelled sets, with the same words
 * and the same register, so the difference is the ruleset. The gate: in the listing fields no record labelled "Cần sửa ngay" gets a lower level, and in the printed
 * text none whose labelled mark is printed there. The report goes to {@code target/long-marks-measure.md}; the held-out sets appear with their totals only.
 */
class LongMarkMeasureTest {

    private static final Path OUT = Path.of("target", "long-marks-measure.md");

    private record Pair(Row row, String before, String after) {
    }

    @Test
    void measureAndHoldTheGate() throws IOException {
        StringBuilder report = new StringBuilder();
        List<String> gate = new ArrayList<>();
        List<String> changes = new ArrayList<>();
        List<String> printed = new ArrayList<>();
        List<String> printedMarks = new ArrayList<>();
        for (Map.Entry<String, TrademarkCatalog> register : GoldenSets.registers().entrySet()) {
            TrademarkScanner before = new TrademarkScanner(GoldenSets.ruleset(PrintedTextTest.BEFORE), register.getValue());
            TrademarkScanner after = new TrademarkScanner(GoldenSets.ruleset(PrintedTextTest.SHIPPED), register.getValue());
            report.append("\n### Register `").append(register.getKey()).append("`\n\n| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |\n")
                    .append("| --- | --- | --- | --- | --- | --- | --- | --- |\n");
            List<String> files = new ArrayList<>(GoldenSets.OPEN);
            files.addAll(GoldenSets.HELD_OUT);
            for (String file : files) {
                List<Row> rows = GoldenSets.read(file);
                List<Pair> fields = rows.parallelStream()
                        .map(row -> new Pair(row, GoldenSets.level(before.scan(row.listing())), GoldenSets.level(after.scan(row.listing())))).toList();
                table(report, file, "fields", fields);
                for (Pair pair : fields) {
                    if (!pair.before().equals(pair.after())) {
                        boolean open = GoldenSets.OPEN.contains(file);
                        String line = register.getKey() + " | " + (open ? pair.row().id() : "(held out)") + " | " + pair.row().expected() + " | " + pair.before() + " | " + pair.after();
                        changes.add(line);
                        if (pair.row().expected().equals(GoldenSets.NOW) && GoldenSets.lower(pair.after(), pair.before())) {
                            gate.add(line);
                        }
                    }
                }
                List<Pair> pictures = rows.parallelStream().filter(row -> !row.imageText().isBlank())
                        .map(row -> new Pair(row, GoldenSets.level(before.scan(row.printed())), GoldenSets.level(after.scanPrinted(row.printed(), Watchlist.EMPTY)))).toList();
                if (!pictures.isEmpty()) {
                    table(report, file, "printed", pictures);
                    pictures.stream().filter(pair -> pair.row().location().equals("image_text") && pair.row().expected().equals(GoldenSets.NOW)
                            && GoldenSets.lower(pair.after(), pair.before())).forEach(pair -> printedMarks.add(register.getKey() + " " + pair.row().id()));
                    pictures.stream().filter(pair -> GoldenSets.OPEN.contains(file) && pair.row().expected().equals(GoldenSets.NOW) && GoldenSets.lower(pair.after(), pair.before()))
                            .forEach(pair -> printed.add("| " + register.getKey() + " | " + pair.row().id() + " | " + pair.row().caseType() + " | " + pair.row().location() + " | "
                                    + pair.row().markText() + " | " + pair.before() + " | " + pair.after() + " |"));
                }
            }
        }
        report.append("\n### Records whose level in the listing fields changes\n\nRegister | Record | Label | Before | After\n--- | --- | --- | --- | ---\n");
        changes.forEach(line -> report.append(line).append('\n'));
        report.append("\n### Printed text: records labelled \"Cần sửa ngay\" that get a lower level\n\n| Register | Record | Group | Where the label puts the mark | Labelled mark | Before | After |\n")
                .append("| --- | --- | --- | --- | --- | --- | --- |\n");
        printed.forEach(line -> report.append(line).append('\n'));
        Files.createDirectories(OUT.getParent());
        Files.writeString(OUT, report, StandardCharsets.UTF_8);

        assertThat(gate).as("records labelled '%s' that get a lower level in the listing fields", GoldenSets.NOW).isEmpty();
        assertThat(printedMarks).as("records labelled '%s' for a mark in the printed text that get a lower level there", GoldenSets.NOW).isEmpty();
    }

    private static void table(StringBuilder report, String file, String text, List<Pair> pairs) {
        for (String label : GoldenSets.LEVELS) {
            List<Pair> of = pairs.stream().filter(pair -> pair.row().expected().equals(label)).toList();
            if (of.isEmpty()) {
                continue;
            }
            report.append("| ").append(file.replace(".jsonl", "")).append(" | ").append(text).append(" | ").append(label).append(" | ").append(of.size());
            report.append(" | ").append(counts(of.stream().map(Pair::before).toList())).append(" | ").append(counts(of.stream().map(Pair::after).toList()));
            report.append(" | ").append(of.stream().filter(pair -> GoldenSets.lower(pair.after(), pair.before())).count());
            report.append(" | ").append(of.stream().filter(pair -> GoldenSets.lower(pair.before(), pair.after())).count()).append(" |\n");
        }
    }

    private static String counts(List<String> levels) {
        return String.join(" / ", GoldenSets.LEVELS.stream().map(level -> String.valueOf(levels.stream().filter(level::equals).count())).toList());
    }
}
