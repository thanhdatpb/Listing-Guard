package com.thanhdatpb.listingguard.workspace.sheets;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Config;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Level;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.ListSource;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.MatchedBy;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Report;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Requirement;
import java.io.IOException;
import java.util.List;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/** The requirements and lists a template file states (ADR-071), on synthetic workbooks: nothing here is a real Amazon template. */
class TemplateRequirementsTest {

    private static final SheetLimits LIMITS = SheetLimits.defaults();
    private static final Config CONFIG = Config.defaults();

    /** Rows above the data of the synthetic template: row 1 settings, row 2 labels, row 3 field names; 8 columns. */
    private static final List<List<String>> HEADER = List.of(
            List.of("TemplateType=synthetic", "Version=0.0"),
            List.of("Seller SKU", "Product Type", "Item Name", "Brand", "Bullet 1", "Search terms", "Color", "Size"),
            List.of("item_sku", "feed_product_type", "item_name", "brand_name", "bullet_point1", "generic_keywords", "color_name", "size_name"));

    private static Report read(byte[] file) {
        return TemplateRequirements.read(file, "Template", HEADER, 3, 4, 8, CONFIG, LIMITS);
    }

    private static Requirement of(Report report, int column) {
        return report.requirements().stream().filter(r -> r.column() == column).findFirst().orElse(null);
    }

    /** The template sheet and, when {@code definitions} is not null, a "Data Definitions" sheet whose rows are given as name, level pairs. */
    private static XSSFWorkbook book(String[][] definitions) {
        XSSFWorkbook book = new XSSFWorkbook();
        Sheet template = book.createSheet("Template");
        for (int r = 0; r < HEADER.size(); r++) {
            row(template, r, HEADER.get(r).toArray(String[]::new));
        }
        row(template, 3, "EX-1", "SHIRT", "Example", "Nobrand", "", "", "Blue", "S");
        if (definitions != null) {
            Sheet sheet = book.createSheet("Data Definitions");
            row(sheet, 0, "Data Definitions for a synthetic template");
            row(sheet, 1, "Group Name", "  Field Name ", "Local Label Name", "Definition", " REQUIRED? ");
            for (int i = 0; i < definitions.length; i++) {
                row(sheet, 2 + i, "Group", definitions[i][0], "", "A definition", definitions[i][1]);
            }
        }
        return book;
    }

    private static void row(Sheet sheet, int index, String... cells) {
        Row row = sheet.createRow(index);
        for (int i = 0; i < cells.length; i++) {
            row.createCell(i).setCellValue(cells[i]);
        }
    }

    @Test
    void aDefinitionSheetGivesEachColumnItsLevelAndKeepsTheWordItWasWrittenWith() throws IOException {
        try (XSSFWorkbook book = book(new String[][] {{"item_sku", "Required"}, {"feed_product_type", "REQUIRED"}, {"item_name", "Conditionally Required"},
                {"brand_name", "Preferred"}, {"bullet_point1", "Desired"}, {"generic_keywords", "optional"}, {"size_name", "Mandatory?"}})) {
            Report report = read(TestWorkbooks.write(book));

            assertThat(of(report, 0).level()).isEqualTo(Level.REQUIRED);
            assertThat(of(report, 0).raw()).isEqualTo("Required");
            assertThat(of(report, 0).matchedBy()).isEqualTo(MatchedBy.FIELD);
            assertThat(of(report, 0).sheet()).isEqualTo("Data Definitions");
            assertThat(of(report, 1).level()).isEqualTo(Level.REQUIRED);
            assertThat(of(report, 1).raw()).isEqualTo("REQUIRED");
            assertThat(of(report, 2).level()).isEqualTo(Level.CONDITIONAL);
            assertThat(of(report, 3).level()).isEqualTo(Level.RECOMMENDED);
            assertThat(of(report, 4).level()).isEqualTo(Level.RECOMMENDED);
            assertThat(of(report, 5).level()).isEqualTo(Level.OPTIONAL);
            assertThat(of(report, 7).level()).isEqualTo(Level.UNKNOWN);
            assertThat(of(report, 7).raw()).isEqualTo("Mandatory?");
            assertThat(of(report, 6)).isNull();

            assertThat(report.coverage().columns()).isEqualTo(8);
            assertThat(report.coverage().withLevel()).isEqualTo(7);
            assertThat(report.coverage().unmatched()).isEqualTo(1);
            assertThat(report.coverage().unknown()).isEqualTo(1);
            assertThat(report.coverage().definitionSheet()).isEqualTo("Data Definitions");
            assertThat(report.coverage().definitionNames()).isEqualTo(7);
            assertThat(report.coverage().complete()).isFalse();
        }
    }

    @Test
    void aNameThatIsNoFieldNameIsTiedToTheLabelRowAndSaidSo() throws IOException {
        try (XSSFWorkbook book = book(new String[][] {{"color", "Required"}, {"Seller  SKU", "Required"}})) {
            Report report = read(TestWorkbooks.write(book));

            assertThat(of(report, 6).level()).isEqualTo(Level.REQUIRED);
            assertThat(of(report, 6).matchedBy()).isEqualTo(MatchedBy.LABEL);
            // equal ignoring case and runs of spaces, never similar
            assertThat(of(report, 0).matchedBy()).isEqualTo(MatchedBy.LABEL);
        }
    }

    @Test
    void aNameNoColumnCarriesIsReportedAndNeverGuessedAtAFuzzyMatch() throws IOException {
        try (XSSFWorkbook book = book(new String[][] {{"item_sku", "Required"}, {"item_sku_2", "Required"}, {"bullet_point", "Required"}})) {
            Report report = read(TestWorkbooks.write(book));

            assertThat(report.requirements()).hasSize(1);
            assertThat(report.coverage().unmatchedNames()).containsExactly("item_sku_2", "bullet_point");
            assertThat(report.coverage().unmatched()).isEqualTo(7);
        }
    }

    @Test
    void twoRowsThatSayTwoThingsAboutOneColumnMakeItUnknownNotRequired() throws IOException {
        try (XSSFWorkbook book = book(new String[][] {{"item_name", "Required"}, {"item_name", "Optional"}})) {
            Report report = read(TestWorkbooks.write(book));

            assertThat(of(report, 2).level()).isEqualTo(Level.UNKNOWN);
            assertThat(of(report, 2).raw()).isEqualTo("Required / Optional");
        }
    }

    @Test
    void aTemplateWithoutADefinitionSheetHasNoLevelAndSaysSo() throws IOException {
        try (XSSFWorkbook book = book(null)) {
            Report report = read(TestWorkbooks.write(book));

            assertThat(report.requirements()).isEmpty();
            assertThat(report.coverage().hasDefinition()).isFalse();
            assertThat(report.coverage().unmatched()).isEqualTo(8);
            assertThat(report.coverage().withLevel()).isZero();
        }
    }

    @Test
    void aSheetWithTheNameButNoHeaderRowIsNotADefinitionSheet() throws IOException {
        try (XSSFWorkbook book = book(null)) {
            Sheet sheet = book.createSheet("Data Definitions");
            row(sheet, 0, "Name", "Something");
            row(sheet, 1, "item_sku", "Required");

            Report report = read(TestWorkbooks.write(book));

            assertThat(report.requirements()).isEmpty();
            assertThat(report.coverage().hasDefinition()).isFalse();
        }
    }

    @Test
    void theNamesOfTheSheetAndTheTitlesAreConfigurable() throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            Sheet template = book.createSheet("Template");
            for (int r = 0; r < HEADER.size(); r++) {
                row(template, r, HEADER.get(r).toArray(String[]::new));
            }
            Sheet sheet = book.createSheet("Attributs");
            row(sheet, 0, "Nom du champ", "Obligatoire");
            row(sheet, 1, "item_sku", "Oui");
            Config config = new Config(List.of("attributs"), List.of("nom du champ"), List.of("obligatoire"), List.of(), List.of("oui"), List.of(),
                    List.of(), List.of());

            Report report = TemplateRequirements.read(TestWorkbooks.write(book), "Template", HEADER, 3, 4, 8, config, LIMITS);

            assertThat(of(report, 0).level()).isEqualTo(Level.REQUIRED);
            assertThat(of(report, 0).raw()).isEqualTo("Oui");
        }
    }

    @Test
    void theListsOfADataValidationAreReadAndAColumnsListIsNeverGuessedFromAFormula() throws IOException {
        try (XSSFWorkbook book = book(null)) {
            Sheet template = book.getSheet("Template");
            DataValidationHelper helper = template.getDataValidationHelper();
            template.addValidationData(helper.createValidation(helper.createExplicitListConstraint(new String[] {"S", "M", "L"}),
                    new CellRangeAddressList(3, 2000, 7, 7)));
            template.addValidationData(helper.createValidation(helper.createFormulaListConstraint("INDIRECT(\"X1\")"),
                    new CellRangeAddressList(3, 2000, 6, 6)));

            Report report = read(TestWorkbooks.write(book));

            assertThat(report.lists()).containsOnlyKeys(7);
            assertThat(report.lists().get(7).values()).containsExactly("S", "M", "L");
            assertThat(report.lists().get(7).source()).isEqualTo(ListSource.VALIDATION);
            assertThat(report.coverage().withList()).isEqualTo(1);
            assertThat(report.coverage().unreadableLists()).containsExactly("VALIDATION_UNRESOLVED:1");
        }
    }

    @Test
    void aSheetOfValidValuesWithOneRowForEachFieldIsReadForTheColumnsTheValidationsDoNotCover() throws IOException {
        try (XSSFWorkbook book = book(null)) {
            Sheet template = book.getSheet("Template");
            DataValidationHelper helper = template.getDataValidationHelper();
            template.addValidationData(helper.createValidation(helper.createExplicitListConstraint(new String[] {"S", "M"}),
                    new CellRangeAddressList(3, 2000, 7, 7)));
            Sheet values = book.createSheet("valid values");
            row(values, 0, "feed_product_type", "SHIRT", "MUG", "", "SHIRT");
            row(values, 1, "Color", "Blue", "Red");
            row(values, 2, "size_name", "XL");
            row(values, 3, "nothing_here", "x");

            Report report = read(TestWorkbooks.write(book));

            assertThat(report.lists().get(1).values()).containsExactly("SHIRT", "MUG");
            assertThat(report.lists().get(1).source()).isEqualTo(ListSource.VALID_VALUES);
            assertThat(report.lists().get(6).values()).containsExactly("Blue", "Red");
            // the validation of the template is what Excel enforces: it is not replaced by the sheet
            assertThat(report.lists().get(7).values()).containsExactly("S", "M");
            assertThat(report.lists().get(7).source()).isEqualTo(ListSource.VALIDATION);
            assertThat(report.coverage().validValuesSheet()).isEqualTo("valid values");
            assertThat(report.coverage().withList()).isEqualTo(3);
        }
    }

    @Test
    void aSheetOfValidValuesWithOneColumnForEachFieldIsReadToo() throws IOException {
        try (XSSFWorkbook book = book(null)) {
            Sheet values = book.createSheet("Valid Values");
            row(values, 0, "feed_product_type", "color_name");
            row(values, 1, "SHIRT", "Blue");
            row(values, 2, "MUG", "Red");
            row(values, 3, "", "Blue");

            Report report = read(TestWorkbooks.write(book));

            assertThat(report.lists().get(1).values()).containsExactly("SHIRT", "MUG");
            assertThat(report.lists().get(6).values()).containsExactly("Blue", "Red");
        }
    }

    @Test
    void aSheetOfValidValuesThatTiesToNoColumnIsReportedNotRead() throws IOException {
        try (XSSFWorkbook book = book(null)) {
            Sheet values = book.createSheet("Valid Values");
            row(values, 0, "SHIRT", "MUG");
            row(values, 1, "HAT", "BAG");

            Report report = read(TestWorkbooks.write(book));

            assertThat(report.lists()).isEmpty();
            assertThat(report.coverage().validValuesSheet()).isNull();
            assertThat(report.coverage().unreadableLists()).containsExactly("VALID_VALUES_UNTIED:Valid Values");
            assertThat(report.coverage().complete()).isFalse();
        }
    }

    @Test
    void aTextTemplateHasNothingToRead() {
        Report report = TemplateRequirements.read("a\tb\nc\td\n".getBytes(java.nio.charset.StandardCharsets.UTF_8), null, List.of(List.of("a", "b")), 1, 2, 2,
                CONFIG, LIMITS);

        assertThat(report.requirements()).isEmpty();
        assertThat(report.coverage().columns()).isEqualTo(2);
        assertThat(report.coverage().hasDefinition()).isFalse();
    }

    @Test
    void theFunctionTheExportAndTheAuditShareJudgesAValueByItsStrippedText() {
        assertThat(TemplateRequirements.invalid(List.of("S", "M"), " S ")).isFalse();
        assertThat(TemplateRequirements.invalid(List.of("S", "M"), "s")).isTrue();
        assertThat(TemplateRequirements.invalid(List.of("S", "M"), "")).isFalse();
        assertThat(TemplateRequirements.invalid(List.of("S", "M"), null)).isFalse();
        assertThat(TemplateRequirements.classify("Conditionally Required", CONFIG)).isEqualTo(Level.CONDITIONAL);
        assertThat(TemplateRequirements.classify("", CONFIG)).isEqualTo(Level.UNKNOWN);
    }
}
