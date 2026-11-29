package com.thanhdatpb.listingguard.api.workspace.family;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a person can do to a column of the grid of a family in one step (ADR-069 §3): put one value into every child ("common"), copy one cell into the whole
 * family, or fill the children from a template of text ({@code {base} - {color}}). Pure functions of the values on the screen: they read no database and write
 * nothing, so the preview a person looks at and the values the page then shows are made by the same code, and the code is tested without a server.
 *
 * <p>A value is looked at by the key of its column (the template's own key). A template names the parent's value of the same column ({@code {base}}) and the
 * other columns by their name; a name is compared the way a header is when a column is guessed for a field (lower case, no accents, only letters and digits), and
 * {@code color} is also the column {@code color_name}.
 */
public final class FamilyOps {

    private FamilyOps() {
    }

    /** A row of the grid with the values it shows now (what was typed, else what is stored), by column key. */
    public record Row(UUID id, String sku, boolean parent, Map<String, String> values) {

        public String value(String key) {
            String value = values.get(key);
            return value == null ? "" : value;
        }
    }

    /** One cell that an operation would change. */
    public record Change(UUID rowId, String sku, String key, String before, String after) {
    }

    /** A child an operation cannot fill, and why: a code of {@code workspace.family.problem.<code>}, with the name it is about. */
    public record Problem(UUID rowId, String sku, String code, String name) {
    }

    /** What an operation would do: the cells it changes and the rows it could not fill. {@code rows} is how many rows it looked at. */
    public record Plan(List<Change> changes, List<Problem> problems, int rows) {

        public boolean blocked() {
            return !problems.isEmpty() && changes.isEmpty();
        }

        /** The new value of a cell the plan changes, or null when it does not touch the cell. */
        public String after(UUID rowId, String key) {
            for (Change change : changes) {
                if (change.rowId().equals(rowId) && change.key().equals(key)) {
                    return change.after();
                }
            }
            return null;
        }
    }

    /** A column as the operations see it: its key, the header the file gave it and the standard field it was given (null for none). */
    public record Column(String key, String header, String target) {
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]*)}");

    private static String lineBreaks(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /** The children among the rows: every row that is not the parent. */
    private static List<Row> children(List<Row> rows) {
        return rows.stream().filter(row -> !row.parent()).toList();
    }

    /**
     * The value of a column that every child has, or null when the children differ (or there are fewer than two of them): the column is "common" and the head of
     * the column edits it for all of them. A column the children all leave empty is common with the empty value.
     */
    public static String commonValue(List<Row> rows, String key) {
        List<Row> children = children(rows);
        if (children.size() < 2) {
            return null;
        }
        String first = lineBreaks(children.get(0).value(key));
        for (Row child : children) {
            if (!lineBreaks(child.value(key)).equals(first)) {
                return null;
            }
        }
        return first;
    }

    /** Put {@code value} into the column of every child (the parent is not touched); a child that already has it is not in the plan. */
    public static Plan common(List<Row> rows, String key, String value) {
        String wanted = lineBreaks(value);
        List<Change> changes = new ArrayList<>();
        List<Row> children = children(rows);
        for (Row child : children) {
            if (!lineBreaks(child.value(key)).equals(wanted)) {
                changes.add(new Change(child.id(), child.sku(), key, child.value(key), wanted));
            }
        }
        return new Plan(List.copyOf(changes), List.of(), children.size());
    }

    /** Copy the value of one cell into the same column of every other row of the family, the parent too. */
    public static Plan cell(List<Row> rows, UUID source, String key) {
        Row from = rows.stream().filter(row -> row.id().equals(source)).findFirst().orElse(null);
        List<Change> changes = new ArrayList<>();
        if (from == null) {
            return new Plan(List.of(), List.of(new Problem(source, "", "row", key)), rows.size());
        }
        String wanted = lineBreaks(from.value(key));
        for (Row row : rows) {
            if (!row.id().equals(source) && !lineBreaks(row.value(key)).equals(wanted)) {
                changes.add(new Change(row.id(), row.sku(), key, row.value(key), wanted));
            }
        }
        return new Plan(List.copyOf(changes), List.of(), rows.size() - 1);
    }

    /** The words of a name that make two names the same: lower case, accents off, only letters and digits ({@code Color Name} and {@code color_name} are one). */
    public static String normalize(String name) {
        String plain = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return plain.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", "");
    }

    /** The names a template may use for each column: its header and its key, each also without a trailing "name" ({@code color_name} is {@code color}). First column wins. */
    public static Map<String, String> names(List<Column> columns) {
        Map<String, String> names = new LinkedHashMap<>();
        for (Column column : columns) {
            for (String raw : List.of(column.header() == null ? "" : column.header(), column.key())) {
                String name = normalize(raw);
                if (name.isEmpty()) {
                    continue;
                }
                names.putIfAbsent(name, column.key());
                if (name.length() > 4 && name.endsWith("name")) {
                    names.putIfAbsent(name.substring(0, name.length() - 4), column.key());
                }
            }
        }
        return names;
    }

    /** The names a template uses, in the order they appear, without {@code base}. */
    public static List<String> placeholders(String template) {
        List<String> found = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(template == null ? "" : template);
        while (matcher.find()) {
            found.add(matcher.group(1).strip());
        }
        return found;
    }

    /**
     * Fill the column {@code key} of every child from a template: {@code {base}} is the parent's value of this column, any other name is the column it names, read
     * from the same child. A name no column has makes the whole plan a problem (nothing is filled: a typo must not fill sixty-five titles with a hole); a child
     * whose value for a name is empty is left out with a problem naming it, so a title is never written with a gap in it.
     */
    public static Plan pattern(List<Row> rows, String key, String template, Map<String, String> names) {
        List<Row> children = children(rows);
        List<Problem> problems = new ArrayList<>();
        String text = template == null ? "" : template.strip();
        if (text.isEmpty()) {
            return new Plan(List.of(), List.of(new Problem(null, "", "pattern.empty", "")), children.size());
        }
        Row parent = rows.stream().filter(Row::parent).findFirst().orElse(null);
        List<String> used = placeholders(text);
        if (used.isEmpty()) {
            return new Plan(List.of(), List.of(new Problem(null, "", "pattern.none", "")), children.size());
        }
        Map<String, String> columnOf = new LinkedHashMap<>();
        for (String name : used) {
            if ("base".equals(normalize(name))) {
                continue;
            }
            String column = names.get(normalize(name));
            if (column == null) {
                problems.add(new Problem(null, "", "pattern.unknown", name));
            } else {
                columnOf.put(name, column);
            }
        }
        if (!problems.isEmpty()) {
            return new Plan(List.of(), List.copyOf(problems), children.size());
        }
        if (used.stream().anyMatch(name -> "base".equals(normalize(name))) && parent == null) {
            return new Plan(List.of(), List.of(new Problem(null, "", "pattern.noparent", "base")), children.size());
        }
        List<Change> changes = new ArrayList<>();
        for (Row child : children) {
            StringBuilder out = new StringBuilder();
            Matcher matcher = PLACEHOLDER.matcher(text);
            int end = 0;
            boolean empty = false;
            while (matcher.find()) {
                out.append(text, end, matcher.start());
                end = matcher.end();
                String name = matcher.group(1).strip();
                String value = "base".equals(normalize(name)) ? lineBreaks(parent.value(key)).strip() : lineBreaks(child.value(columnOf.get(name))).strip();
                if (value.isEmpty()) {
                    problems.add(new Problem(child.id(), child.sku(), "pattern.value", name));
                    empty = true;
                    break;
                }
                out.append(value);
            }
            if (empty) {
                continue;
            }
            out.append(text, end, text.length());
            String filled = out.toString().strip();
            if (!lineBreaks(child.value(key)).equals(filled)) {
                changes.add(new Change(child.id(), child.sku(), key, child.value(key), filled));
            }
        }
        return new Plan(List.copyOf(changes), List.copyOf(problems), children.size());
    }
}
