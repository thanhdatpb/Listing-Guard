package com.thanhdatpb.listingguard.api.workspace.requirements;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Row;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Snapshot;
import com.thanhdatpb.listingguard.workspace.sheets.HeaderGuess;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Coverage;
import com.thanhdatpb.listingguard.workspace.sheets.WorkbookInfo;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The text of the command {@code workspace template requirements} (ADR-071 §3): the coverage of what was read from a template, and the table of its columns.
 * {@link #ofFile} reads a file on the person's own computer and writes nothing to the database, so the real template can be checked before anything is turned
 * on; {@link #ofSnapshot} says what is stored. Nothing of any listing is read: only the header rows of a template and its definition sheets.
 */
public final class TemplateRequirementsReport {

    private static final int LIST_PREVIEW = 6;

    private TemplateRequirementsReport() {
    }

    /** Reads a template file and prints what the workspace would understand of it. Writes nothing. */
    public static void ofFile(String file, String sheetName, String fieldRowText, TemplateRequirementProperties properties, PrintStream out) throws IOException {
        if (file == null || file.isBlank()) {
            throw new IllegalArgumentException("--file=<template> is required.");
        }
        Path path = Path.of(file.strip());
        byte[] bytes = Files.readAllBytes(path);
        SheetLimits limits = SheetLimits.defaults();
        WorkbookInfo info = SheetReader.inspect(bytes, limits);
        if (!info.format().isExcel()) {
            out.println("The file is not an Excel workbook (" + info.format() + "): a text table has no definition sheet and no list of valid values.");
            return;
        }
        String sheet = sheetName;
        if (sheet == null) {
            sheet = info.sheets().stream().max(Comparator.comparingInt(s -> s.preview().rows().stream().mapToInt(List::size).sum())).orElseThrow().name();
        }
        SheetGrid grid = SheetReader.read(bytes, sheet, limits);
        HeaderGuess guess = HeaderGuess.of(grid);
        Integer given = fieldRowText == null ? null : Integer.valueOf(fieldRowText.strip());
        int fieldRow = given != null ? given : guess.fieldRow();
        int first = given != null ? fieldRow + 1 : guess.firstDataRow();
        if (fieldRow < 1 || first <= fieldRow) {
            throw new IllegalArgumentException("No row of field names was found: pass --field-row=<n>.");
        }
        List<String> names = grid.row(fieldRow);
        int width = names.size();
        while (width > 0 && (names.get(width - 1) == null || names.get(width - 1).isBlank())) {
            width--;
        }
        List<TemplateColumn> columns = WorkspaceTemplates.columnsOf(names, width);
        List<List<String>> headerRows = new ArrayList<>();
        for (int r = 1; r < first; r++) {
            headerRows.add(grid.row(r));
        }
        out.println("Template " + path.getFileName() + ": sheet '" + sheet + "', field names in row " + fieldRow + (given == null ? " (guessed)" : "") + ", data from row "
                + first + ", " + width + " columns.");
        out.println("(Not verified with a real Amazon file. Nothing is written to the database.)");
        TemplateRequirements.Report report = TemplateRequirements.read(bytes, sheet, headerRows, fieldRow, first, width, properties.config(), limits);
        Coverage c = report.coverage();
        out.println();
        out.println("Definition sheet: " + (c.hasDefinition() ? "'" + c.definitionSheet() + "' (" + c.definitionNames() + " names)"
                : "none found (looked for " + properties.definitionSheets() + " with a row that has a title of " + properties.fieldHeaders() + " and of "
                + properties.levelHeaders() + "). Mark the columns by hand in the Console."));
        out.println("Columns: " + c.columns() + "; with a level: " + c.withLevel() + "; not tied to a definition: " + c.unmatched() + "; level not understood: " + c.unknown()
                + "; with a list of valid values: " + c.withList() + (c.validValuesSheet() == null ? "" : " (sheet of values '" + c.validValuesSheet() + "' read)") + ".");
        out.println("Coverage: " + (c.complete() ? "complete" : "partial") + (c.unreadableLists().isEmpty() ? "" : "; lists not read: " + c.unreadableLists()));
        if (!c.unmatchedNames().isEmpty()) {
            out.println("Names of the definition sheet that no column carries (the first " + c.unmatchedNames().size() + "): " + c.unmatchedNames());
        }
        out.println();
        out.println(String.format("%-4s %-12s %-40s %-10s %-26s %-6s %s", "Col", "Level", "Field name (row " + fieldRow + ")", "Tied by", "Word of the file", "List", "Header"));
        for (TemplateColumn column : columns) {
            TemplateRequirements.Requirement requirement = report.requirements().stream().filter(r -> r.column() == column.index()).findFirst().orElse(null);
            TemplateRequirements.ValueList list = report.lists().get(column.index());
            out.println(String.format("%-4s %-12s %-40s %-10s %-26s %-6s %s", WorkspaceTemplates.letters(column.index()),
                    requirement == null ? "not tied" : requirement.level().name(), cut(column.key(), 40), requirement == null ? "" : requirement.matchedBy().name(),
                    requirement == null ? "" : cut(requirement.raw(), 26), list == null ? "" : String.valueOf(list.values().size()), cut(column.header(), 40)));
        }
        out.println();
        for (TemplateRequirements.ValueList list : report.lists().values()) {
            TemplateColumn column = columns.get(list.column());
            out.println("List of " + WorkspaceTemplates.letters(list.column()) + " " + cut(column.key(), 40) + " (" + list.source() + ", " + list.values().size() + " values): "
                    + list.values().stream().limit(LIST_PREVIEW).toList() + (list.values().size() > LIST_PREVIEW ? " ..." : ""));
        }
    }

    /** What is stored for one template version. */
    public static void ofSnapshot(Template template, Snapshot snapshot, PrintStream out) {
        String head = "Template " + (template.sourceFileName() == null ? "(no file name)" : template.sourceFileName()) + " v" + template.version() + " (" + template.id() + ")";
        if (snapshot == null) {
            out.println(head + ": the requirements were never read. Run again with --refresh.");
            return;
        }
        RequirementModels.Coverage c = snapshot.coverage();
        long manual = snapshot.rows().values().stream().filter(Row::manual).count();
        out.println(head + ": requirements version " + snapshot.version() + ", " + c.status() + ".");
        out.println("  Columns: " + c.columns() + "; with a level: " + c.withLevel() + "; not tied: " + c.unmatched() + "; level not understood: " + c.unknown() + "; with a list: "
                + c.withList() + "; marked by hand: " + manual + ".");
        out.println("  Definition sheet: " + (c.definitionSheet() == null ? "none" : "'" + c.definitionSheet() + "'") + (c.unreadableLists().isEmpty() ? "" : "; lists not read: " + c.unreadableLists()));
    }

    private static String cut(String text, int max) {
        String value = text == null ? "" : text.replace('\n', ' ').strip();
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}
