package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code workspace roundtrip} on five invented templates: three Amazon macro workbooks of the structure the other tests model (settings, labels and field names
 * above the data) and the two Etsy sheets of {@code eval/roundtrip/}. Every cell is compared; the full reports go to {@code target/roundtrip-samples.md}.
 * Nothing here says that a real template of a marketplace comes through.
 */
class WorkspaceRoundtripSamplesTest {

    private static Map<String, byte[]> samples() throws IOException {
        Map<String, byte[]> samples = new LinkedHashMap<>();
        samples.put("amazon-shirts.xlsm", ExportFixtures.flatFileXlsm("A-"));
        // codes that look like numbers, prices written as text, text that looks like a formula or a date, outer space, an emoji
        samples.put("amazon-codes.xlsm", WorkspaceFixtures.asMacroEnabled(ExportFixtures.flatFile(List.of(
                List.of("0012345678905", "SHIRT", "=SUM(A1)", "Nobrand", "", "", "", "12345678901234567890", "  padded  ", "2026-12-03", "Line one\nLine two",
                        "XL", "Blue", "19.50", "007", "TRUE"),
                List.of("00000", "MUG", "Mug 🦉 \"quoted\", with a comma", "Nobrand", "", "", "", "+84", "-0", "1e3", "", "", "", 0.1, 1000000, "")))));
        List<String> more = new ArrayList<>(ExportFixtures.FIELDS);
        more.add("extra_column");
        List<Object> row = new ArrayList<>(ExportFixtures.dataRows("E-").get(3));
        row.add("kept as it is");
        samples.put("amazon-extra-column.xlsm", WorkspaceFixtures.asMacroEnabled(ExportFixtures.flatFile(more, List.of(row), false)));
        Path eval = Path.of("..", "eval", "roundtrip");
        for (String name : List.of("etsy-listings.csv", "etsy-tricky.csv")) {
            samples.put(name, Files.readAllBytes(eval.resolve(name)));
        }
        return samples;
    }

    @Test
    void theInventedTemplatesComeBackCellForCell() throws IOException {
        Path folder = Files.createTempDirectory("lg-rt-samples");
        StringBuilder report = new StringBuilder();
        List<String> summary = new ArrayList<>();
        for (var sample : samples().entrySet()) {
            Path file = folder.resolve(sample.getKey());
            Files.write(file, sample.getValue());
            ByteArrayOutputStream captured = new ByteArrayOutputStream();
            WorkspaceRoundtrip.run(file.toString(), null, null, null, new PrintStream(captured, true, StandardCharsets.UTF_8));
            String text = captured.toString(StandardCharsets.UTF_8);
            report.append("### ").append(sample.getKey()).append("\n\n```\n").append(text).append("```\n\n");
            text.lines().filter(line -> line.startsWith("Compared the ")).forEach(line -> summary.add(sample.getKey() + ": " + line));
        }
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target", "roundtrip-samples.md"), report.toString());

        assertThat(summary).hasSize(8).allSatisfy(line -> assertThat(line).contains(" 0 different"));
        assertThat(report.toString()).doesNotContain("THE MACRO PROJECT CHANGED");
    }
}
