package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.ListingCloner.Pair;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Mapping;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.workspace.sheets.HeaderGuess;
import com.thanhdatpb.listingguard.workspace.sheets.SheetCell;
import com.thanhdatpb.listingguard.workspace.sheets.SheetFormat;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import com.thanhdatpb.listingguard.workspace.sheets.SheetValidations;
import com.thanhdatpb.listingguard.workspace.sheets.SheetWriter;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import com.thanhdatpb.listingguard.workspace.sheets.WorkbookInfo;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * {@code workspace roundtrip} (ADR-063 §12): for a person who runs it on a real template on their own computer. It reads the file, builds the columns and
 * the guessed mapping the way an import would, writes the data rows back with {@link SheetWriter} into a new temporary folder, reads them again and
 * prints every cell that is not the same and every part of the package that changed. With {@code --clone-to} it prints how the columns of two
 * templates pair up, by {@link ListingCloner#pairs}. It writes nothing to a database and calls no network; its output names cells and values of the
 * person's own file, so it is for their screen, not for a log. Nothing in it is verified against a real Amazon file: that is what it is for.
 */
final class WorkspaceRoundtrip {

    private static final int MAX_DIFFS = 60;
    private static final int SHOW = 40;

    private WorkspaceRoundtrip() {
    }

    private record Loaded(byte[] bytes, SheetFormat format, String sheet, SheetGrid grid, int fieldRow, int firstDataRow, Template template) {
    }

    /**
     * What {@code --simulate-changed} asks for (ADR-070 §7): the file an export of "only the children that are new or changed" would make, so a person can check it with the
     * real template. {@code changed} are the SKUs of the children that count as new or changed, {@code stopped} the SKUs of children sent as a row of the operation delete.
     * With {@code onlyChanged} (ADR-101) {@code previous} is the file of the last export, and a row found in it is written with the changed cells only.
     */
    record Simulate(List<String> changed, List<String> stopped, boolean withParent, String updateValue, String deleteValue, boolean onlyChanged, String previous) {

        Simulate {
            changed = changed == null ? List.of() : List.copyOf(changed);
            stopped = stopped == null ? List.of() : List.copyOf(stopped);
            updateValue = updateValue == null ? "" : updateValue.strip();
            deleteValue = deleteValue == null || deleteValue.isBlank() ? "Delete" : deleteValue.strip();
        }

        Simulate(List<String> changed, List<String> stopped, boolean withParent, String updateValue, String deleteValue) {
            this(changed, stopped, withParent, updateValue, deleteValue, false, null);
        }

        static List<String> skus(String list) {
            if (list == null || list.isBlank()) {
                return List.of();
            }
            List<String> found = new ArrayList<>();
            for (String part : list.split(",")) {
                if (!part.isBlank()) {
                    found.add(part.strip());
                }
            }
            return found;
        }
    }

    static void run(String file, String sheet, String fieldRow, String cloneTo, PrintStream out) throws IOException {
        run(file, sheet, fieldRow, cloneTo, null, out);
    }

    static void run(String file, String sheet, String fieldRow, String cloneTo, Simulate simulate, PrintStream out) throws IOException {
        if (file == null || file.isBlank()) {
            throw new IllegalArgumentException("--file=<template> is required.");
        }
        if (simulate != null && simulate.onlyChanged() && (simulate.previous() == null || simulate.previous().isBlank())) {
            throw new IllegalArgumentException("--simulate-only-changed-cells needs --simulate-previous=<the file of the last export>.");
        }
        StandardTargets targets = StandardTargets.load();
        SheetLimits limits = SheetLimits.defaults();
        Integer row = fieldRow == null ? null : Integer.valueOf(fieldRow.strip());
        Loaded loaded = load(Path.of(file), sheet, row, targets, limits);
        out.println("File " + Path.of(file).getFileName() + ": " + loaded.format() + ", sheet '" + loaded.sheet() + "', field names in row "
                + loaded.fieldRow() + ", data from row " + loaded.firstDataRow() + ", " + loaded.template().columns().size() + " columns.");
        out.println("(Not verified with a real " + (loaded.format() == SheetFormat.CSV ? "Etsy" : "Amazon")
                + " file: the mapping below is the guess of standard-targets.yaml.)");
        Path folder = Files.createTempDirectory("lg-roundtrip-");
        List<Map<String, String>> rows = dataRows(loaded);
        out.println(rows.size() + " data rows read.");
        boolean[] numeric = WorkspaceExports.numericColumns(loaded.template(), targets);
        List<List<SheetCell>> cells = new ArrayList<>();
        rows.forEach(data -> cells.add(WorkspaceExports.cells(loaded.template(), data, numeric)));
        if (loaded.format().isExcel()) {
            String name = "roundtrip." + (loaded.format() == SheetFormat.XLSM ? "xlsm" : "xlsx");
            byte[] written = SheetWriter.workbook(loaded.bytes(), loaded.sheet(), loaded.firstDataRow(), cells, limits);
            Files.write(folder.resolve(name), written);
            out.println("Wrote " + folder.resolve(name));
            compare(out, "workbook", loaded, SheetReader.read(written, loaded.sheet(), limits), false);
            parts(out, loaded.bytes(), written);
            var report = SheetValidations.read(loaded.bytes(), loaded.sheet(), loaded.firstDataRow(), limits);
            out.println("List validations: " + report.listRules() + " list rules read on " + report.allowed().size() + " columns, " + report.unresolved()
                    + " not resolved, " + report.extensionRules() + " in the extension part (not read), " + report.otherRules() + " of other kinds.");
        } else if (loaded.format() != SheetFormat.CSV) {
            out.println("The template has no workbook (a text file): only the text file is made.");
        }
        if (loaded.format() == SheetFormat.CSV) {
            // a comma-separated file (an Etsy listing sheet) comes back as one: quoted cells keep their commas, quotes and line breaks
            byte[] written = csv(loaded.template().headerRows(), loaded.template().columns().size(), cells);
            Files.write(folder.resolve("roundtrip.csv"), written);
            out.println("Wrote " + folder.resolve("roundtrip.csv"));
            compare(out, "CSV file", loaded, SheetReader.read(written, "data", limits), false);
        } else {
            SheetWriter.TextFile text = SheetWriter.delimited(loaded.template().headerRows(), loaded.template().columns().size(), cells, TextEncoding.UTF_8);
            Files.write(folder.resolve("roundtrip.txt"), text.bytes());
            out.println("Wrote " + folder.resolve("roundtrip.txt") + " (" + text.replacedCells() + " cells had a tab or a line break replaced by a space).");
            compare(out, "text file", loaded, SheetReader.read(text.bytes(), "data", limits), true);
        }
        if (simulate != null) {
            out.println();
            simulate(out, loaded, rows, simulate, targets, limits, folder);
        }
        if (cloneTo != null && !cloneTo.isBlank()) {
            Loaded second = load(Path.of(cloneTo), sheet, null, targets, limits);
            out.println();
            out.println("Columns of " + Path.of(file).getFileName() + " paired with " + Path.of(cloneTo).getFileName()
                    + " (the pairing of the clone: the n-th column of a standard field, then the same header):");
            clonePairs(out, loaded.template(), second.template());
        }
    }

    // ------------------------------------------------------------------ reading

    private static Loaded load(Path path, String sheetName, Integer fieldRowOption, StandardTargets targets, SheetLimits limits) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        WorkbookInfo info = SheetReader.inspect(bytes, limits);
        String sheet = sheetName;
        if (sheet == null) {
            sheet = info.sheets().stream().max(java.util.Comparator.comparingInt(s -> s.preview().rows().stream().mapToInt(List::size).sum()))
                    .orElseThrow().name();
        }
        SheetGrid grid = SheetReader.read(bytes, sheet, limits);
        boolean etsy = info.format() == SheetFormat.CSV;
        HeaderGuess guess = HeaderGuess.of(grid);
        // a CSV listing sheet has one row of names, on top
        int fieldRow = fieldRowOption != null ? fieldRowOption : etsy ? 1 : guess.fieldRow();
        int first = fieldRowOption != null || etsy ? fieldRow + 1 : guess.firstDataRow();
        if (fieldRow < 1 || first <= fieldRow) {
            throw new IllegalArgumentException("No row of field names was found: pass --field-row=<n>.");
        }
        List<String> names = grid.row(fieldRow);
        int width = TemplateService.trimmedWidth(names);
        List<TemplateColumn> columns = WorkspaceTemplates.columnsOf(names, width);
        Map<String, String> mapping = new LinkedHashMap<>();
        Set<String> single = new LinkedHashSet<>();
        for (TemplateColumn column : columns) {
            var guessed = targets.guess(etsy ? Marketplace.ETSY : Marketplace.AMAZON, column.header());
            if (guessed.isPresent() && (guessed.get().multiple() || single.add(guessed.get().key()))) {
                mapping.put(column.key(), guessed.get().key());
            }
        }
        List<List<String>> headerRows = new ArrayList<>();
        for (int r = 1; r < first; r++) {
            headerRows.add(grid.row(r));
        }
        Template template = new Template(null, null, null, etsy ? TemplateKind.ETSY_FIELDS : TemplateKind.AMAZON_BULK, 1, info.format().name(), path.getFileName().toString(), null, sheet,
                fieldRow, first, headerRows, columns, new Mapping(mapping, Map.of(), Map.of()), WorkspaceTemplates.headerHash(columns), true, null);
        return new Loaded(bytes, info.format(), sheet, grid, fieldRow, first, template);
    }

    /** UTF-8, one record a line (CRLF); a cell with a comma, a quote, a line break or outer space is quoted, its quotes doubled (RFC 4180). */
    private static byte[] csv(List<List<String>> headerRows, int width, List<List<SheetCell>> rows) {
        StringBuilder text = new StringBuilder();
        headerRows.forEach(row -> record(text, row, width));
        rows.forEach(row -> record(text, row.stream().map(cell -> cell == null || cell.isBlank() ? "" : cell.text()).toList(), width));
        return text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void record(StringBuilder text, List<String> cells, int width) {
        for (int i = 0; i < width; i++) {
            String cell = i < cells.size() && cells.get(i) != null ? cells.get(i) : "";
            boolean quote = cell.indexOf(',') >= 0 || cell.indexOf('"') >= 0 || cell.indexOf('\n') >= 0 || cell.indexOf('\r') >= 0 || !cell.equals(cell.strip());
            if (i > 0) {
                text.append(',');
            }
            text.append(quote ? "\"" + cell.replace("\"", "\"\"") + "\"" : cell);
        }
        text.append("\r\n");
    }

    /** The data rows as the import reads them: a blank cell is not kept, a blank row is skipped. */
    private static List<Map<String, String>> dataRows(Loaded loaded) {
        List<Map<String, String>> rows = new ArrayList<>();
        List<TemplateColumn> columns = loaded.template().columns();
        for (int r = loaded.firstDataRow(); r <= loaded.grid().rowCount(); r++) {
            List<String> cells = loaded.grid().row(r);
            Map<String, String> data = new LinkedHashMap<>();
            for (int i = 0; i < columns.size() && i < cells.size(); i++) {
                if (cells.get(i) != null && !cells.get(i).isBlank()) {
                    data.put(columns.get(i).key(), cells.get(i));
                }
            }
            if (!data.isEmpty()) {
                rows.add(data);
            }
        }
        return rows;
    }

    // ------------------------------------------------------------------ comparing

    private static String shown(String value) {
        String clean = value.replace("\n", "\\n").replace("\t", "\\t").replace("\r", "\\r");
        return clean.length() > SHOW ? clean.substring(0, SHOW) + "..." : clean;
    }

    private static boolean sameNumber(String a, String b) {
        try {
            return new BigDecimal(a.strip()).compareTo(new BigDecimal(b.strip())) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** Compares rows above the data and every data row (same order as the file: the roundtrip does not reorder). */
    private static void compare(PrintStream out, String what, Loaded loaded, SheetGrid again, boolean replaceBreaks) {
        int width = loaded.template().columns().size();
        int different = 0;
        int numberOnly = 0;
        int cellsCompared = 0;
        List<String> lines = new ArrayList<>();
        List<Integer> dataRowNumbers = new ArrayList<>();
        for (int r = loaded.firstDataRow(); r <= loaded.grid().rowCount(); r++) {
            if (!loaded.grid().row(r).stream().allMatch(c -> c == null || c.isBlank())) {
                dataRowNumbers.add(r);
            }
        }
        List<Integer> sourceRows = new ArrayList<>();
        for (int r = 1; r < loaded.firstDataRow(); r++) {
            sourceRows.add(r);
        }
        int above = sourceRows.size();
        sourceRows.addAll(dataRowNumbers);
        for (int i = 0; i < sourceRows.size(); i++) {
            int sourceRow = sourceRows.get(i);
            int targetRow = i < above ? sourceRow : loaded.firstDataRow() + (i - above);
            List<String> before = loaded.grid().row(sourceRow);
            List<String> after = again.row(targetRow);
            for (int c = 0; c < width; c++) {
                String a = c < before.size() && before.get(c) != null ? before.get(c) : "";
                String b = c < after.size() && after.get(c) != null ? after.get(c) : "";
                String expected = replaceBreaks ? a.replaceAll("[\t\r\n\u0085\u2028\u2029]", " ") : a;
                cellsCompared++;
                if (expected.equals(b)) {
                    continue;
                }
                if (sameNumber(a, b)) {
                    numberOnly++;
                    continue;
                }
                different++;
                if (lines.size() < MAX_DIFFS) {
                    lines.add("  " + WorkspaceTemplates.letters(c) + sourceRow + ": '" + shown(a) + "' became '" + shown(b) + "'");
                }
            }
        }
        out.println("Compared the " + what + ": " + cellsCompared + " cells, " + different + " different, " + numberOnly
                + " the same number written another way (for example 19.50 and 19.5).");
        lines.forEach(out::println);
        if (different > lines.size()) {
            out.println("  ... and " + (different - lines.size()) + " more.");
        }
    }

    private static Map<String, String> hashes(byte[] zip) throws IOException {
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                try {
                    parts.put(entry.getName(), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes())));
                } catch (java.security.NoSuchAlgorithmException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return parts;
    }

    private static void parts(PrintStream out, byte[] before, byte[] after) throws IOException {
        Map<String, String> a = hashes(before);
        Map<String, String> b = hashes(after);
        Set<String> all = new TreeSet<>(a.keySet());
        all.addAll(b.keySet());
        int same = 0;
        List<String> changed = new ArrayList<>();
        for (String name : all) {
            if (!b.containsKey(name)) {
                changed.add("  removed: " + name);
            } else if (!a.containsKey(name)) {
                changed.add("  added:   " + name);
            } else if (a.get(name).equals(b.get(name))) {
                same++;
            } else {
                changed.add("  changed: " + name + (name.toLowerCase(Locale.ROOT).contains("vba") ? "   <-- THE MACRO PROJECT CHANGED" : ""));
            }
        }
        out.println("Package parts: " + same + " unchanged, " + changed.size() + " not. (The sheet written, shared strings and styles change by design.)");
        changed.forEach(out::println);
        out.println("  macro project: " + (a.keySet().stream().anyMatch(n -> n.toLowerCase(Locale.ROOT).contains("vba"))
                ? (a.entrySet().stream().filter(e -> e.getKey().toLowerCase(Locale.ROOT).contains("vba")).allMatch(e -> e.getValue().equals(b.get(e.getKey())))
                        ? "kept byte for byte" : "CHANGED") : "none"));
    }

    // ------------------------------------------------------------------ the export of the changed rows (ADR-070 §7)

    private static String valueOf(Map<String, String> row, String key) {
        return key == null ? "" : row.getOrDefault(key, "");
    }

    private static String keyOf(Template template, String target) {
        return template.mapping().targets().entrySet().stream().filter(e -> target.equals(e.getValue())).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    /**
     * Makes the file that the export of "only the new or changed children" would make from the rows of this file: the parent rows of the sets they belong to (unless
     * {@code --simulate-no-parent}), the rows named in {@code --simulate-changed}, and the rows named in {@code --simulate-stopped} with the operation of a delete in the column
     * that was given the standard field {@code operation}. It then reads the file again and says which rows are there and what the operation column holds, so the person can
     * try the real file on the marketplace. Nothing is verified against a real file; nothing is written outside the temporary folder.
     */
    private static void simulate(PrintStream out, Loaded loaded, List<Map<String, String>> rows, Simulate simulate, StandardTargets targets, SheetLimits limits,
                                 Path folder) throws IOException {
        Template template = loaded.template();
        String skuKey = keyOf(template, "sku");
        String parentKey = keyOf(template, "parent_sku");
        String operationKey = WorkspaceExports.operationKey(template);
        out.println("Simulated export of the new or changed rows (ADR-070 §7). Not verified with a real Amazon file: the values the marketplace accepts in the operation column are unknown.");
        if (skuKey == null) {
            out.println("  No column was guessed to be the SKU, so no row can be chosen. Give the column a header the guess knows, or fix the mapping first.");
            return;
        }
        Map<String, Map<String, String>> bySku = new LinkedHashMap<>();
        rows.forEach(row -> bySku.put(valueOf(row, skuKey), row));
        Set<String> parents = new LinkedHashSet<>();
        List<String> missing = new ArrayList<>();
        Map<String, String> actions = new LinkedHashMap<>();
        Set<String> chosen = new LinkedHashSet<>();
        for (String sku : simulate.changed()) {
            Map<String, String> row = bySku.get(sku);
            if (row == null) {
                missing.add(sku);
                continue;
            }
            chosen.add(sku);
            if (!simulate.updateValue().isEmpty()) {
                actions.put(sku, simulate.updateValue());
            }
            String parent = valueOf(row, parentKey);
            if (!parent.isEmpty() && bySku.containsKey(parent)) {
                parents.add(parent);
            }
        }
        for (String sku : simulate.stopped()) {
            Map<String, String> row = bySku.get(sku);
            if (row == null) {
                missing.add(sku);
                continue;
            }
            chosen.add(sku);
            actions.put(sku, simulate.deleteValue());
            String parent = valueOf(row, parentKey);
            if (!parent.isEmpty() && bySku.containsKey(parent)) {
                parents.add(parent);
            }
        }
        if (!missing.isEmpty()) {
            out.println("  Not found in the file (left out): " + String.join(", ", missing));
        }
        if (simulate.withParent()) {
            for (String parent : parents) {
                chosen.add(parent);
                if (!simulate.updateValue().isEmpty()) {
                    actions.putIfAbsent(parent, simulate.updateValue());
                }
            }
        }
        if (operationKey == null && !actions.isEmpty()) {
            out.println("  No column was guessed to be the operation (a header such as update_delete), so the operation is not written; the rows below keep what the file has.");
        }
        List<String> order = new ArrayList<>(chosen);
        order.sort(java.util.Comparator.<String, String>comparing(sku -> {
            String parent = valueOf(bySku.get(sku), parentKey);
            return parent.isEmpty() ? sku : parent;
        }).thenComparingInt(sku -> valueOf(bySku.get(sku), parentKey).isEmpty() ? 0 : 1).thenComparing(sku -> sku));
        CellsPlan plan = null;
        if (simulate.onlyChanged()) {
            plan = cellsPlan(out, loaded, simulate, skuKey, targets, limits);
            if (plan == null) {
                return;
            }
        }
        List<Map<String, String>> picked = new ArrayList<>();
        List<String> cellNotes = new ArrayList<>();
        for (String sku : order) {
            Map<String, String> row = new LinkedHashMap<>(bySku.get(sku));
            String action = actions.get(sku);
            if (action != null && operationKey != null) {
                row.put(operationKey, action);
            }
            if (plan != null) {
                if (simulate.stopped().contains(sku)) {
                    cellNotes.add("full row: it is sent as a delete");
                } else if (plan.before().get(sku) == null) {
                    cellNotes.add("full row: not in the previous file");
                } else {
                    Set<String> changed = ChangedCells.changed(template, bySku.get(sku), plan.before().get(sku));
                    changed.remove(operationKey);
                    Set<String> written = new LinkedHashSet<>(plan.always());
                    written.addAll(changed);
                    row.keySet().retainAll(written);
                    row.put(operationKey, plan.value());
                    cellNotes.add(writtenCells(template, row, changed));
                }
            }
            picked.add(row);
        }
        boolean[] numeric = WorkspaceExports.numericColumns(template, targets);
        List<List<SheetCell>> cells = new ArrayList<>();
        picked.forEach(data -> cells.add(WorkspaceExports.cells(template, data, numeric)));
        if (loaded.format().isExcel()) {
            String name = "simulate." + (loaded.format() == SheetFormat.XLSM ? "xlsm" : "xlsx");
            Files.write(folder.resolve(name), SheetWriter.workbook(loaded.bytes(), loaded.sheet(), loaded.firstDataRow(), cells, limits));
            out.println("  Wrote " + folder.resolve(name));
        }
        SheetWriter.TextFile text = SheetWriter.delimited(template.headerRows(), template.columns().size(), cells, TextEncoding.UTF_8);
        Files.write(folder.resolve("simulate.txt"), text.bytes());
        out.println("  Wrote " + folder.resolve("simulate.txt") + ": " + picked.size() + " rows of the " + rows.size() + " of the file (" + parents.size() + " parent rows"
                + (simulate.withParent() ? "" : " left out") + ", " + simulate.changed().size() + " changed, " + simulate.stopped().size() + " stopped).");
        SheetGrid again = SheetReader.read(text.bytes(), "data", limits);
        int operationIndex = -1;
        for (int i = 0; i < template.columns().size(); i++) {
            if (template.columns().get(i).key().equals(operationKey)) {
                operationIndex = i;
            }
        }
        out.println("  Operation column: " + (operationKey == null ? "none" : template.columns().get(operationIndex).header() + " (column " + WorkspaceTemplates.letters(operationIndex) + ")"));
        int above = template.headerRows().size();
        for (int i = 0; i < order.size(); i++) {
            List<String> cellsRead = again.row(loaded.firstDataRow() + i);
            String operation = operationIndex >= 0 && operationIndex < cellsRead.size() ? cellsRead.get(operationIndex) : "";
            out.println("    " + order.get(i) + (valueOf(bySku.get(order.get(i)), parentKey).isEmpty() ? "  [parent or alone]" : "  [child of " + valueOf(bySku.get(order.get(i)), parentKey) + "]")
                    + (operationIndex >= 0 ? "  operation: " + (operation == null || operation.isBlank() ? "(empty)" : operation) : ""));
            if (plan != null) {
                out.println("      " + cellNotes.get(i));
            }
        }
        out.println("  The rows above the data (" + above + ") are the ones of the template, unchanged.");
    }

    // ------------------------------------------------------------------ the changed cells only (ADR-101)

    private record CellsPlan(String value, Set<String> always, Map<String, Map<String, String>> before) {
    }

    /** Null, with the reason printed, when the template cannot say what a partial update is or the previous file is of another template. */
    private static CellsPlan cellsPlan(PrintStream out, Loaded loaded, Simulate simulate, String skuKey, StandardTargets targets, SheetLimits limits)
            throws IOException {
        Template template = loaded.template();
        TemplateRequirements.Report report = TemplateRequirements.read(loaded.bytes(), loaded.sheet(), template.headerRows(), loaded.fieldRow(), loaded.firstDataRow(),
                template.columns().size(), TemplateRequirements.Config.defaults(), limits);
        String value = ChangedCells.partialValue(template, report, targets);
        if (value == null) {
            out.println("  No changed cells only: the list of the operation column of this template has no partial update, and the value is never guessed.");
            return null;
        }
        Loaded previous = load(Path.of(simulate.previous()), loaded.sheet(), loaded.fieldRow(), targets, limits);
        if (!previous.template().headerHash().equals(template.headerHash())) {
            out.println("  No changed cells only: the columns of the previous file are not the columns of this one.");
            return null;
        }
        Map<String, Map<String, String>> before = new LinkedHashMap<>();
        dataRows(previous).forEach(row -> before.put(valueOf(row, skuKey), row));
        out.println("  Changed cells only, compared with " + Path.of(simulate.previous()).getFileName() + ": operation '" + value
                + "'. Not verified with a real upload.");
        return new CellsPlan(value, ChangedCells.always(template, report, targets), before);
    }

    private static String writtenCells(Template template, Map<String, String> row, Set<String> changed) {
        List<String> written = new ArrayList<>();
        List<String> emptied = new ArrayList<>();
        for (TemplateColumn column : template.columns()) {
            String header = column.header().isBlank() ? column.key() : column.header();
            String value = row.getOrDefault(column.key(), "");
            if (!value.isEmpty()) {
                written.add(header + "=" + shown(value) + (changed.contains(column.key()) ? " (changed)" : ""));
            } else if (changed.contains(column.key())) {
                emptied.add(header);
            }
        }
        return "cells written: " + String.join(", ", written)
                + (emptied.isEmpty() ? "" : "; emptied, left blank so the old value stays: " + String.join(", ", emptied));
    }

    // ------------------------------------------------------------------ the clone's pairing

    private static void clonePairs(PrintStream out, Template source, Template target) {
        List<Pair> pairs = ListingCloner.pairs(source, target);
        Set<String> sourceDone = new LinkedHashSet<>();
        Set<String> targetDone = new LinkedHashSet<>();
        out.println("  pairs (" + pairs.size() + "):");
        for (Pair p : pairs) {
            out.println("    " + p.sourceHeader() + "  ->  " + p.targetHeader() + (p.target() == null ? "   [same header]" : "   [" + p.target() + "]"));
            sourceDone.add(p.sourceKey());
            targetDone.add(p.targetKey());
        }
        out.println("  columns of the first template with nowhere to go:");
        source.columns().stream().filter(c -> !sourceDone.contains(c.key())).forEach(c -> out.println("    " + (c.header().isBlank() ? c.key() : c.header())
                + (source.mapping().targets().containsKey(c.key()) ? "   [" + source.mapping().targets().get(c.key()) + "]" : "")));
        out.println("  columns of the second template that nothing fills:");
        target.columns().stream().filter(c -> !targetDone.contains(c.key())).forEach(c -> out.println("    " + (c.header().isBlank() ? c.key() : c.header())
                + (target.mapping().targets().containsKey(c.key()) ? "   [" + target.mapping().targets().get(c.key()) + "]" : "")));
    }
}
