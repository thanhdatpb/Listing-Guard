package com.thanhdatpb.listingguard.workspace.sheets;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What an account's own template file says about its columns (ADR-071): which columns it requires and which values it accepts. The file is the
 * most official source the workspace has (Amazon's own template), and the structure of these files is <b>not verified against a real one</b>:
 * nothing here is guessed, so a column that cannot be tied to a definition is reported as such and a word that is not a known level is
 * {@link Level#UNKNOWN}.
 *
 * <p>Two things are read, both only as the file saved them (no macro runs, no formula is evaluated, the limits of {@link SheetLimits} hold):
 * <ol>
 * <li><b>The definition sheet</b> (by configured name, {@code Data Definitions} by default): a header row is found by its cells (a column of
 * field names and a column of requirement levels, both by configured titles, case-insensitive); every row below gives a name and a level. A name is
 * tied to the template's columns by the row of field names first and by the label rows after it; the name must be equal (ignoring case and
 * spaces), a name that is only similar is not tied. A name that two rows give with two different levels is {@link Level#UNKNOWN}.</li>
 * <li><b>The valid values</b>: the list rules of the data validations of the template's sheet ({@link SheetValidations}) and, for a column those
 * do not cover, a sheet of values (by configured name, {@code Valid Values} by default) in either of the two layouts the match decides (one row per
 * field, or one column per field); a sheet that ties to no column is reported as not read.</li>
 * </ol>
 *
 * <p>The class takes the lock of {@link XlsxReader} through the readers it calls. It is not Spring and has no database.
 */
public final class TemplateRequirements {

    /** The most values a column's list may hold; a longer list is not read (the same limit as {@link SheetValidations#MAX_LIST}). */
    public static final int MAX_LIST = SheetValidations.MAX_LIST;
    private static final int HEADER_SCAN_ROWS = 40;

    private TemplateRequirements() {
    }

    /** The level of a column as the template states it. {@code UNKNOWN}: the template names the column but the word is not one of these. */
    public enum Level {
        REQUIRED, CONDITIONAL, RECOMMENDED, OPTIONAL, UNKNOWN
    }

    /** How a name of the definition sheet was tied to a column. */
    public enum MatchedBy {
        FIELD, LABEL
    }

    /** Where a list of values came from. */
    public enum ListSource {
        VALIDATION, VALID_VALUES
    }

    /**
     * What to look for. Every list is compared ignoring case, spaces at the ends and runs of spaces; the first title of a header row that is in a list
     * is the column.
     */
    public record Config(List<String> definitionSheets, List<String> fieldHeaders, List<String> levelHeaders, List<String> validValuesSheets,
                         List<String> requiredWords, List<String> conditionalWords, List<String> recommendedWords, List<String> optionalWords) {

        public Config {
            definitionSheets = norm(definitionSheets);
            fieldHeaders = norm(fieldHeaders);
            levelHeaders = norm(levelHeaders);
            validValuesSheets = norm(validValuesSheets);
            requiredWords = norm(requiredWords);
            conditionalWords = norm(conditionalWords);
            recommendedWords = norm(recommendedWords);
            optionalWords = norm(optionalWords);
        }

        public static Config defaults() {
            return new Config(List.of("Data Definitions"), List.of("Field Name", "Attribute Name", "Attribute", "Field"),
                    List.of("Required?", "Required", "Requirement", "Requirement Level"), List.of("Valid Values"), List.of("Required"),
                    List.of("Conditionally Required", "Conditional"), List.of("Preferred", "Desired", "Recommended"), List.of("Optional"));
        }

        private static List<String> norm(List<String> in) {
            return in == null ? List.of() : in.stream().filter(s -> s != null && !s.isBlank()).map(TemplateRequirements::normalize).distinct().toList();
        }
    }

    /** One column's requirement. {@code raw} is the word as the file wrote it, kept for display; {@code sheet} is the definition sheet it was read from. */
    public record Requirement(int column, Level level, String raw, String sheet, MatchedBy matchedBy) {
    }

    /** The valid values of one column, in the order the file lists them. */
    public record ValueList(int column, List<String> values, ListSource source, String sheet) {

        public ValueList {
            values = List.copyOf(values);
        }
    }

    /**
     * How much of the template was understood.
     *
     * @param columns          the columns of the template
     * @param withLevel        the columns a definition row was tied to (their level may still be UNKNOWN)
     * @param unmatched        the columns no definition row was tied to ({@code columns - withLevel})
     * @param unknown          the columns tied to a row whose level is not a known word
     * @param withList         the columns that have a list of valid values
     * @param definitionSheet  the name of the definition sheet that was read, null when the file has none
     * @param definitionNames  the names the definition sheet lists
     * @param unmatchedNames   the names of the definition sheet no column carries (a sample, in file order)
     * @param unreadableLists  codes of the lists that could not be read: {@code VALIDATION_UNRESOLVED:n}, {@code VALIDATION_EXTENSION:n},
     *                         {@code VALIDATION_FAILED}, {@code VALID_VALUES_UNTIED:<sheet>}, {@code VALID_VALUES_FAILED:<sheet>},
     *                         {@code LIST_TOO_LONG:n}
     * @param validValuesSheet the name of the sheet of values that was read, null when none
     */
    public record Coverage(int columns, int withLevel, int unmatched, int unknown, int withList, String definitionSheet, int definitionNames,
                           List<String> unmatchedNames, List<String> unreadableLists, String validValuesSheet) {

        public Coverage {
            unmatchedNames = List.copyOf(unmatchedNames);
            unreadableLists = List.copyOf(unreadableLists);
        }

        /** True when every column of the template has a level and every list that the file declares was read. */
        public boolean complete() {
            return columns > 0 && unmatched == 0 && unknown == 0 && unreadableLists.isEmpty();
        }

        public boolean hasDefinition() {
            return definitionSheet != null;
        }
    }

    public record Report(List<Requirement> requirements, Map<Integer, ValueList> lists, Coverage coverage) {

        public Report {
            requirements = List.copyOf(requirements);
            lists = java.util.Collections.unmodifiableMap(new TreeMap<>(lists));
        }
    }

    /** The report of a file that has nothing to read (a text table, or none of the sheets this looks for). */
    public static Report none(int columns) {
        return new Report(List.of(), Map.of(), new Coverage(columns, 0, columns, 0, 0, null, 0, List.of(), List.of(), null));
    }

    /**
     * Reads the requirements of a template.
     *
     * @param workbook    the template file as stored
     * @param mainSheet   the sheet of the listings (its data validations hold the lists); null for none
     * @param headerRows  the rows above the first data row as the template stored them (row 1 first)
     * @param fieldRow    the 1-based row of the field names
     * @param firstDataRow the 1-based first data row
     * @param width       the number of columns of the template
     * @throws SheetRejected a file that is not a workbook that can be read
     */
    public static Report read(byte[] workbook, String mainSheet, List<List<String>> headerRows, int fieldRow, int firstDataRow, int width,
                              Config config, SheetLimits limits) {
        SheetFormat format = SheetReader.detect(workbook, limits);
        if (!format.isExcel()) {
            return none(width);
        }
        WorkbookInfo info = SheetReader.inspect(workbook, limits);
        Names names = new Names(headerRows, fieldRow, width);
        Map<Integer, List<Found>> found = new LinkedHashMap<>();
        String definitionSheet = null;
        int definitionNames = 0;
        List<String> unmatchedNames = new ArrayList<>();
        String sheet = sheetNamed(info, config.definitionSheets());
        if (sheet != null) {
            SheetGrid grid = SheetReader.read(workbook, sheet, limits);
            List<String[]> rows = definitionRows(grid, config);
            if (rows != null) {
                definitionSheet = sheet;
                Set<String> seen = new LinkedHashSet<>();
                for (String[] row : rows) {
                    String name = normalize(row[0]);
                    if (!seen.add(name + "|" + normalize(row[1]))) {
                        continue;
                    }
                    definitionNames++;
                    Names.Match match = names.find(row[0]);
                    if (match == null) {
                        if (unmatchedNames.size() < 20 && !unmatchedNames.contains(row[0].strip())) {
                            unmatchedNames.add(row[0].strip());
                        }
                        continue;
                    }
                    Level level = classify(row[1], config);
                    for (int column : match.columns()) {
                        found.computeIfAbsent(column, c -> new ArrayList<>()).add(new Found(level, row[1].strip(), match.by()));
                    }
                }
            }
        }
        List<Requirement> requirements = new ArrayList<>();
        int unknown = 0;
        for (Map.Entry<Integer, List<Found>> entry : new TreeMap<>(found).entrySet()) {
            Requirement requirement = combine(entry.getKey(), entry.getValue(), definitionSheet);
            requirements.add(requirement);
            if (requirement.level() == Level.UNKNOWN) {
                unknown++;
            }
        }
        List<String> unreadable = new ArrayList<>();
        Map<Integer, ValueList> lists = new LinkedHashMap<>();
        if (mainSheet != null) {
            readValidations(workbook, mainSheet, firstDataRow, width, limits, lists, unreadable);
        }
        String valuesSheet = sheetNamed(info, config.validValuesSheets());
        String valuesRead = null;
        if (valuesSheet != null) {
            valuesRead = readValidValues(workbook, valuesSheet, names, width, limits, lists, unreadable);
        }
        Coverage coverage = new Coverage(width, requirements.size(), Math.max(0, width - requirements.size()), unknown, lists.size(), definitionSheet,
                definitionNames, unmatchedNames, unreadable, valuesRead);
        return new Report(requirements, lists, coverage);
    }

    // ------------------------------------------------------------------ the definition sheet

    private record Found(Level level, String raw, MatchedBy by) {
    }

    private static Requirement combine(int column, List<Found> all, String sheet) {
        Found first = all.get(0);
        boolean same = all.stream().allMatch(f -> f.level() == first.level());
        if (same) {
            MatchedBy by = all.stream().anyMatch(f -> f.by() == MatchedBy.FIELD) ? MatchedBy.FIELD : MatchedBy.LABEL;
            return new Requirement(column, first.level(), first.raw(), sheet, by);
        }
        // two rows say two things about one column: not guessed
        String raw = String.join(" / ", all.stream().map(Found::raw).distinct().toList());
        return new Requirement(column, Level.UNKNOWN, raw.length() > 200 ? raw.substring(0, 200) : raw, sheet, first.by());
    }

    /** The (name, level word) of every row of the definition sheet below its header row, or null when no row of the first rows has both header titles. */
    private static List<String[]> definitionRows(SheetGrid grid, Config config) {
        for (int r = 1; r <= Math.min(grid.rowCount(), HEADER_SCAN_ROWS); r++) {
            List<String> cells = grid.row(r);
            int nameColumn = -1;
            int levelColumn = -1;
            for (int c = 0; c < cells.size(); c++) {
                String title = normalize(cells.get(c));
                if (nameColumn < 0 && config.fieldHeaders().contains(title)) {
                    nameColumn = c;
                } else if (levelColumn < 0 && config.levelHeaders().contains(title)) {
                    levelColumn = c;
                }
            }
            if (nameColumn >= 0 && levelColumn >= 0) {
                List<String[]> rows = new ArrayList<>();
                for (int i = r + 1; i <= grid.rowCount(); i++) {
                    List<String> row = grid.row(i);
                    String name = nameColumn < row.size() ? row.get(nameColumn).strip() : "";
                    if (name.isEmpty()) {
                        continue;
                    }
                    rows.add(new String[] {name, levelColumn < row.size() ? row.get(levelColumn).strip() : ""});
                }
                return rows;
            }
        }
        return null;
    }

    /** The level a word names, {@link Level#UNKNOWN} for any other word and for none. */
    public static Level classify(String raw, Config config) {
        String word = normalize(raw);
        if (word.isEmpty()) {
            return Level.UNKNOWN;
        }
        if (config.conditionalWords().contains(word)) {
            return Level.CONDITIONAL;
        }
        if (config.requiredWords().contains(word)) {
            return Level.REQUIRED;
        }
        if (config.recommendedWords().contains(word)) {
            return Level.RECOMMENDED;
        }
        if (config.optionalWords().contains(word)) {
            return Level.OPTIONAL;
        }
        return Level.UNKNOWN;
    }

    // ------------------------------------------------------------------ tying a name to columns

    /** The names of a template's columns: the row of field names first, then the other rows above the data (the labels), nearest the field row first. */
    private static final class Names {

        record Match(List<Integer> columns, MatchedBy by) {
        }

        private final List<Map<String, List<Integer>>> byRow = new ArrayList<>();
        private final MatchedBy[] kinds;

        Names(List<List<String>> headerRows, int fieldRow, int width) {
            List<Integer> order = new ArrayList<>();
            order.add(fieldRow);
            for (int distance = 1; distance < Math.max(fieldRow, headerRows.size() + 1); distance++) {
                if (fieldRow - distance >= 1) {
                    order.add(fieldRow - distance);
                }
                if (fieldRow + distance <= headerRows.size()) {
                    order.add(fieldRow + distance);
                }
            }
            kinds = new MatchedBy[order.size()];
            for (int i = 0; i < order.size(); i++) {
                int rowNumber = order.get(i);
                kinds[i] = i == 0 ? MatchedBy.FIELD : MatchedBy.LABEL;
                Map<String, List<Integer>> map = new LinkedHashMap<>();
                List<String> row = rowNumber >= 1 && rowNumber <= headerRows.size() ? headerRows.get(rowNumber - 1) : List.of();
                for (int c = 0; c < Math.min(width, row.size()); c++) {
                    String name = normalize(row.get(c));
                    if (!name.isEmpty()) {
                        map.computeIfAbsent(name, n -> new ArrayList<>()).add(c);
                    }
                }
                byRow.add(map);
            }
        }

        /** The columns a name is tied to, from the first row that has it, or null. */
        Match find(String name) {
            String key = normalize(name);
            if (key.isEmpty()) {
                return null;
            }
            for (int i = 0; i < byRow.size(); i++) {
                List<Integer> columns = byRow.get(i).get(key);
                if (columns != null) {
                    return new Match(columns, kinds[i]);
                }
            }
            return null;
        }
    }

    // ------------------------------------------------------------------ the lists of valid values

    private static void readValidations(byte[] workbook, String mainSheet, int firstDataRow, int width, SheetLimits limits,
                                        Map<Integer, ValueList> lists, List<String> unreadable) {
        SheetValidations.Report report;
        try {
            report = SheetValidations.read(workbook, mainSheet, firstDataRow, limits);
        } catch (SheetRejected e) {
            unreadable.add("VALIDATION_FAILED");
            return;
        }
        report.allowed().forEach((column, values) -> {
            if (column < width) {
                lists.put(column, new ValueList(column, new ArrayList<>(new LinkedHashSet<>(values)), ListSource.VALIDATION, mainSheet));
            }
        });
        if (report.unresolved() > 0) {
            unreadable.add("VALIDATION_UNRESOLVED:" + report.unresolved());
        }
        if (report.extensionRules() > 0) {
            unreadable.add("VALIDATION_EXTENSION:" + report.extensionRules());
        }
    }

    /**
     * Reads a sheet of values for the columns that have no list yet. A row-per-field layout (the name in the first cell of a row, its values after it) and a
     * column-per-field layout (the names in a row, the values below each) are both tried against the template's own names; the layout that ties more
     * columns is read, and a sheet that ties none is reported. Returns the sheet's name when it was read, else null.
     */
    private static String readValidValues(byte[] workbook, String sheet, Names names, int width, SheetLimits limits, Map<Integer, ValueList> lists,
                                          List<String> unreadable) {
        SheetGrid grid;
        try {
            grid = SheetReader.read(workbook, sheet, limits);
        } catch (SheetRejected e) {
            unreadable.add("VALID_VALUES_FAILED:" + sheet);
            return null;
        }
        Map<Integer, List<String>> byRow = new LinkedHashMap<>();
        int rowTies = 0;
        for (int r = 1; r <= grid.rowCount(); r++) {
            List<String> row = grid.row(r);
            if (row.isEmpty() || row.get(0).isBlank()) {
                continue;
            }
            Names.Match match = names.find(row.get(0));
            if (match != null) {
                rowTies++;
                List<String> values = distinct(row.subList(1, row.size()));
                match.columns().forEach(column -> byRow.putIfAbsent(column, values));
            }
        }
        Map<Integer, List<String>> byColumn = new LinkedHashMap<>();
        int columnTies = 0;
        int top = 0;
        for (int r = 1; r <= Math.min(grid.rowCount(), 10) && top == 0; r++) {
            if (!grid.row(r).isEmpty()) {
                top = r;
            }
        }
        if (top > 0) {
            List<String> header = grid.row(top);
            for (int c = 0; c < header.size(); c++) {
                Names.Match match = names.find(header.get(c));
                if (match == null) {
                    continue;
                }
                columnTies++;
                List<String> cells = new ArrayList<>();
                for (int r = top + 1; r <= grid.rowCount(); r++) {
                    List<String> row = grid.row(r);
                    cells.add(c < row.size() ? row.get(c) : "");
                }
                List<String> values = distinct(cells);
                match.columns().forEach(column -> byColumn.putIfAbsent(column, values));
            }
        }
        if (rowTies == 0 && columnTies == 0) {
            unreadable.add("VALID_VALUES_UNTIED:" + sheet);
            return null;
        }
        Map<Integer, List<String>> chosen = rowTies >= columnTies ? byRow : byColumn;
        int tooLong = 0;
        for (Map.Entry<Integer, List<String>> entry : chosen.entrySet()) {
            int column = entry.getKey();
            if (column >= width || lists.containsKey(column) || entry.getValue().isEmpty()) {
                continue;
            }
            if (entry.getValue().size() > MAX_LIST) {
                tooLong++;
                continue;
            }
            lists.put(column, new ValueList(column, entry.getValue(), ListSource.VALID_VALUES, sheet));
        }
        if (tooLong > 0) {
            unreadable.add("LIST_TOO_LONG:" + tooLong);
        }
        return sheet;
    }

    private static List<String> distinct(List<String> cells) {
        Set<String> values = new LinkedHashSet<>();
        for (String cell : cells) {
            String value = cell == null ? "" : cell.strip();
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        return new ArrayList<>(values);
    }

    private static String sheetNamed(WorkbookInfo info, List<String> wanted) {
        for (String name : wanted) {
            for (WorkbookInfo.SheetInfo sheet : info.sheets()) {
                if (normalize(sheet.name()).equals(name)) {
                    return sheet.name();
                }
            }
        }
        return null;
    }

    /** A name or a title for comparison: no space at the ends or doubled, no non-breaking space, lower case. */
    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replace(' ', ' ').strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** True when a stored value is outside the list; the one function the background audit and the export both use (ADR-071 §5). */
    public static boolean invalid(java.util.Collection<String> allowed, String value) {
        String clean = value == null ? "" : value.strip();
        return !clean.isEmpty() && !allowed.contains(clean);
    }

    /** Whether the file is one this class can look at: an Excel workbook. */
    public static boolean readable(byte[] workbook, SheetLimits limits) {
        try {
            return SheetReader.detect(workbook, limits).isExcel();
        } catch (SheetRejected e) {
            return false;
        }
    }
}
