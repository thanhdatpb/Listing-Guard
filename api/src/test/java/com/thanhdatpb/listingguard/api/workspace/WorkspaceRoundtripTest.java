package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/** {@code workspace roundtrip} (ADR-063 §12) on synthetic files: no database, nothing written but the temporary folder it names. */
class WorkspaceRoundtripTest {

    private static String run(String file, String sheet, String fieldRow, String cloneTo) throws IOException {
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        WorkspaceRoundtrip.run(file, sheet, fieldRow, cloneTo, new PrintStream(captured, true, StandardCharsets.UTF_8));
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void aMacroTemplateComesBackWithItsCellsItsMacroAndAReportOfEveryDifference() throws IOException {
        Path dir = Files.createTempDirectory("lg-rt-test");
        Path file = dir.resolve("template.xlsm");
        Files.write(file, ExportFixtures.flatFileXlsm("R-"));

        String report = run(file.toString(), null, null, null);

        assertThat(report).contains("XLSM").contains("sheet 'Template'").contains("field names in row 3").contains("5 data rows read")
                .contains("Compared the workbook:").contains(" 0 different").contains("Compared the text file:").contains(" 0 different")
                .contains("macro project: kept byte for byte").contains("List validations: 2 list rules")
                .contains("1 cells had a tab or a line break replaced");
        assertThat(report).doesNotContain("THE MACRO PROJECT CHANGED");
        assertThat(report).contains("Not verified with a real Amazon file");
        // the files are in a folder of their own
        String written = report.lines().filter(l -> l.startsWith("Wrote ") && l.contains("roundtrip.xlsm")).findFirst().orElseThrow();
        Path out = Path.of(written.substring("Wrote ".length()));
        assertThat(out).exists();
        assertThat(out.getParent().resolve("roundtrip.txt")).exists();
    }

    @Test
    void aTextTemplateMakesOnlyTheTextFileAndTheFieldRowCanBeGiven() throws IOException {
        Path dir = Files.createTempDirectory("lg-rt-test");
        Path file = dir.resolve("template.tsv");
        Files.write(file, WorkspaceFixtures.flatFileTsv("T-"));

        String report = run(file.toString(), null, "3", null);

        assertThat(report).contains("TSV").contains("no workbook").contains("Compared the text file:").contains(" 0 different")
                .doesNotContain("Compared the workbook");
        assertThatThrownBy(() -> run(null, null, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cloneToPrintsThePairsOfTheColumnsTheColumnsWithNowhereToGoAndTheColumnsNothingFills() throws IOException {
        Path dir = Files.createTempDirectory("lg-rt-test");
        Path one = dir.resolve("one.xlsx");
        Path two = dir.resolve("two.xlsx");
        Files.write(one, ExportFixtures.flatFile("A-"));
        List<String> other = new ArrayList<>(ExportFixtures.FIELDS);
        other.remove("x_custom_flag");
        other.add("extra_column");
        Files.write(two, ExportFixtures.flatFile(other, List.of(), false));

        String report = run(one.toString(), "Template", null, two.toString());

        assertThat(report).contains("paired with two.xlsx").contains("item_sku  ->  item_sku").contains("item_name  ->  item_name")
                .contains("columns of the first template with nowhere to go:").contains("x_custom_flag")
                .contains("columns of the second template that nothing fills:").contains("extra_column");
    }

    // ------------------------------------------------------------------ the export of the changed rows (ADR-070 §7)

    private static Path setsFile(boolean withOperation) throws IOException {
        Path dir = Files.createTempDirectory("lg-rt-sim");
        Path file = dir.resolve("template.tsv");
        String tail = withOperation ? "\tupdate_delete" : "";
        String blank = withOperation ? "\t" : "";
        String text = "TemplateType=synthetic\tVersion=0.0\n"
                + "Label of item_sku\tLabel of parent_sku\tLabel of parent_child\tLabel of item_name" + (withOperation ? "\tLabel of update_delete" : "") + "\n"
                + "item_sku\tparent_sku\tparent_child\titem_name" + tail + "\n"
                + "P1\t\tparent\tMug" + blank + "\n"
                + "P1-1\tP1\tchild\tMug red" + blank + "\n"
                + "P1-2\tP1\tchild\tMug blue" + blank + "\n"
                + "P1-3\tP1\tchild\tMug green" + blank + "\n"
                + "P2\t\tparent\tCup" + blank + "\n"
                + "P2-1\tP2\tchild\tCup tall" + blank + "\n";
        Files.writeString(file, text);
        return file;
    }

    private static String simulate(Path file, WorkspaceRoundtrip.Simulate simulate) throws IOException {
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        WorkspaceRoundtrip.run(file.toString(), null, "3", null, simulate, new PrintStream(captured, true, StandardCharsets.UTF_8));
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void simulateMakesTheFileOfTheChangedRowsWithTheirParentAndTheOperationOfEachRow() throws IOException {
        Path file = setsFile(true);
        String report = simulate(file, new WorkspaceRoundtrip.Simulate(List.of("P1-2"), List.of("P1-3"), true, "PartialUpdate", "Delete"));
        assertThat(report).contains("Simulated export of the new or changed rows").contains("Not verified with a real Amazon file").contains("Operation column: update_delete")
                .contains("3 rows of the 6 of the file").contains("1 parent rows");
        assertThat(report).contains("P1  [parent or alone]  operation: PartialUpdate").contains("P1-2  [child of P1]  operation: PartialUpdate")
                .contains("P1-3  [child of P1]  operation: Delete").doesNotContain("P2").doesNotContain("P1-1");
        String written = report.lines().filter(l -> l.trim().startsWith("Wrote ") && l.contains("simulate.txt")).findFirst().orElseThrow();
        Path out = Path.of(written.trim().substring("Wrote ".length()).split(": ")[0]);
        List<String> lines = Files.readAllLines(out);
        // the three rows of the template, then the parent and its two rows, parent first
        assertThat(lines).hasSize(6);
        assertThat(lines.get(3)).startsWith("P1\t").endsWith("PartialUpdate");
        assertThat(lines.get(5)).startsWith("P1-3\t").endsWith("Delete");
    }

    @Test
    void simulateWithoutTheParentLeavesItOutAndWithoutAnOperationColumnSaysSo() throws IOException {
        String noParent = simulate(setsFile(true), new WorkspaceRoundtrip.Simulate(List.of("P1-2"), List.of(), false, "", ""));
        assertThat(noParent).contains("1 rows of the 6").contains("1 parent rows left out").contains("P1-2  [child of P1]").doesNotContain("[parent or alone]");
        String none = simulate(setsFile(false), new WorkspaceRoundtrip.Simulate(List.of("P1-2"), List.of("P1-3"), true, "PartialUpdate", "Delete"));
        assertThat(none).contains("No column was guessed to be the operation").contains("Operation column: none");
        String unknown = simulate(setsFile(true), new WorkspaceRoundtrip.Simulate(List.of("NOPE"), List.of(), true, "", ""));
        assertThat(unknown).contains("Not found in the file (left out): NOPE");
    }

    // ------------------------------------------------------------------ the changed cells only of a partial update (ADR-101)

    private static Path partialFile(String name, List<String> operations, String... row) throws IOException {
        Path file = Files.createTempDirectory("lg-rt-cells").resolve(name);
        List<String> fields = List.of("item_sku", "update_delete", "item_name", "color_name");
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            var sheet = book.createSheet("Template");
            sheet.createRow(0).createCell(0).setCellValue("TemplateType=synthetic");
            for (int r = 1; r <= 3; r++) {
                var cells = sheet.createRow(r);
                for (int i = 0; i < fields.size(); i++) {
                    cells.createCell(i).setCellValue(r < 3 ? fields.get(i) : row[i]);
                }
            }
            var helper = sheet.getDataValidationHelper();
            sheet.addValidationData(helper.createValidation(helper.createExplicitListConstraint(operations.toArray(String[]::new)),
                    new CellRangeAddressList(3, 500, 1, 1)));
            var definitions = book.createSheet("Data Definitions");
            List<List<String>> rows = List.of(List.of("Field Name", "Required?"), List.of("item_sku", "Required"), List.of("item_name", "Required"),
                    List.of("color_name", "Optional"));
            for (int r = 0; r < rows.size(); r++) {
                var cells = definitions.createRow(r);
                cells.createCell(0).setCellValue(rows.get(r).get(0));
                cells.createCell(1).setCellValue(rows.get(r).get(1));
            }
            try (var out = Files.newOutputStream(file)) {
                book.write(out);
            }
        }
        return file;
    }

    private static String cells(Path now, Path previous) throws IOException {
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        WorkspaceRoundtrip.run(now.toString(), "Template", "3", null,
                new WorkspaceRoundtrip.Simulate(List.of("A1"), List.of(), false, "", "", true, previous.toString()),
                new PrintStream(captured, true, StandardCharsets.UTF_8));
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void simulateOfTheChangedCellsNamesEveryCellItWouldWrite() throws IOException {
        List<String> operations = List.of("Update", "PartialUpdate", "Delete");
        Path before = partialFile("before.xlsx", operations, "A1", "Update", "Mug", "Red");
        Path now = partialFile("now.xlsx", operations, "A1", "Update", "Mug", "Blue");

        String report = cells(now, before);

        assertThat(report).contains("Changed cells only, compared with before.xlsx: operation 'PartialUpdate'").contains("Not verified with a real upload")
                .contains("cells written: item_sku=A1, update_delete=PartialUpdate, item_name=Mug, color_name=Blue (changed)");
        // a cell that was emptied stays blank and is named
        assertThat(cells(partialFile("now.xlsx", operations, "A1", "Update", "Mug", ""), before))
                .contains("emptied, left blank so the old value stays: color_name");
        // without the value in the list of the template nothing is guessed
        assertThat(cells(partialFile("now.xlsx", List.of("Update", "Delete"), "A1", "Update", "Mug", "Blue"), before))
                .contains("has no partial update").doesNotContain("cells written");
    }
}
