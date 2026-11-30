package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Which cells of a listing's columns the field of a finding is in (ADR-073 §6): the field path a finding uses ({@code title}, {@code bullet_points[1]},
 * {@code tags[3]}, {@code col:5}) read back through the same column uses the standard fields are built from ({@link ListingContent}). A list counts the entries
 * that have text, in the order of the columns, and cuts a cell at the separator of the list where the template says it holds several. A field no column holds
 * is nowhere. Nothing is read from a database.
 */
@Component
@QueueEnabled
public class CellLocator {

    /**
     * One cell, or one entry of a cell that holds a list.
     *
     * @param part      the index of the entry among the cell's parts when the cell holds several, else -1 (the whole cell)
     * @param separator what the parts are cut at, null for a whole cell
     */
    public record Cell(String key, String header, int part, String separator) {

        public boolean whole() {
            return part < 0;
        }

        /** The text of the cell, or of its entry, in these columns; empty when there is none. */
        public String textIn(Map<String, String> data) {
            String value = data.getOrDefault(key, "");
            if (whole()) {
                return value;
            }
            String[] parts = value.split(Pattern.quote(separator), -1);
            return part < parts.length ? parts[part] : "";
        }

        /** The value of the whole cell with this text in the place of the entry (or of the cell). */
        public String put(Map<String, String> data, String text) {
            if (whole()) {
                return text;
            }
            String[] parts = data.getOrDefault(key, "").split(Pattern.quote(separator), -1);
            if (part >= parts.length) {
                return data.getOrDefault(key, "");
            }
            parts[part] = text;
            return join(parts);
        }

        /** The value of the whole cell without the entry (a whole cell: empty). */
        public String without(Map<String, String> data) {
            if (whole()) {
                return "";
            }
            List<String> kept = new ArrayList<>(List.of(data.getOrDefault(key, "").split(Pattern.quote(separator), -1)));
            if (part < kept.size()) {
                kept.remove(part);
            }
            return join(kept.toArray(String[]::new));
        }

        private String join(String[] parts) {
            return String.join(separator, parts);
        }
    }

    private final ListingContent content;
    private final StandardTargets targets;

    public CellLocator(ListingContent content, StandardTargets targets) {
        this.content = content;
        this.targets = targets;
    }

    /** The cells of a field path in a listing's columns; empty when no column holds it. */
    public List<Cell> locate(Marketplace marketplace, Template template, Map<String, String> data, String field) {
        if (field == null || field.isBlank()) {
            return List.of();
        }
        if (field.startsWith("col:")) {
            try {
                int index = Integer.parseInt(field.substring(4));
                return template.columns().stream().filter(c -> c.index() == index).findFirst().map(c -> List.of(new Cell(c.key(), header(c), -1, null)))
                        .orElse(List.of());
            } catch (NumberFormatException e) {
                return List.of();
            }
        }
        int bracket = field.indexOf('[');
        String base = bracket < 0 ? field : field.substring(0, bracket);
        int wanted = -1;
        if (bracket >= 0) {
            try {
                wanted = Integer.parseInt(field.substring(bracket + 1, field.length() - 1));
            } catch (NumberFormatException e) {
                return List.of();
            }
        }
        List<StandardFields.ColumnUse> uses = content.uses(template, data).stream().filter(use -> base.equals(use.target())).toList();
        if (uses.isEmpty()) {
            return List.of();
        }
        if (wanted < 0) {
            List<Cell> filled = uses.stream().filter(use -> !data.getOrDefault(use.dataKey(), "").isBlank()).map(CellLocator::cell).toList();
            // a field that is empty (a required one that is missing) is its first column
            return filled.isEmpty() ? List.of(cell(uses.get(0))) : filled;
        }
        String separator = targets.find(marketplace, base).map(target -> template.mapping().separators().getOrDefault(base, target.defaultSeparator()))
                .flatMap(name -> name == null ? java.util.Optional.empty() : targets.separator(name)).orElse(null);
        int seen = 0;
        for (StandardFields.ColumnUse use : uses) {
            String value = data.getOrDefault(use.dataKey(), "").strip();
            if (value.isEmpty()) {
                continue;
            }
            if (separator == null || !value.contains(separator)) {
                if (seen++ == wanted) {
                    return List.of(cell(use));
                }
                continue;
            }
            String[] parts = data.get(use.dataKey()).split(Pattern.quote(separator), -1);
            for (int i = 0; i < parts.length; i++) {
                if (!parts[i].isBlank() && seen++ == wanted) {
                    return List.of(new Cell(use.dataKey(), label(use), i, separator));
                }
            }
        }
        return List.of();
    }

    /** The column of a template with this header (or key), compared ignoring case and the spaces at the ends; empty when the template has none. */
    public java.util.Optional<Cell> column(Template template, String headerOrKey) {
        String wanted = headerOrKey == null ? "" : headerOrKey.strip();
        return template.columns().stream().filter(c -> header(c).equalsIgnoreCase(wanted) || c.key().equalsIgnoreCase(wanted)).findFirst()
                .map(c -> new Cell(c.key(), header(c), -1, null));
    }

    /**
     * Whether a bulk change may write this column: never what names the row or its set (the SKU, the parent SKU, parent or child), who is responsible for it, or
     * what a file asks the marketplace to do with it.
     */
    public boolean editable(Marketplace marketplace, Template template, Map<String, String> data, String key) {
        String target = content.uses(template, data).stream().filter(use -> use.dataKey().equals(key)).map(StandardFields.ColumnUse::target)
                .filter(Objects::nonNull).findFirst().orElseGet(() -> template.mapping().targets().get(key));
        if (target == null) {
            return true;
        }
        return targets.find(marketplace, target).map(found -> switch (found.kind()) {
            case SKU, PARENT_SKU, PARENT_CHILD, OWNER, ACTION -> false;
            default -> true;
        }).orElse(true);
    }

    /** The headers of the columns a bulk change may write in a listing, in the order of the template. */
    public List<String> editableHeaders(Marketplace marketplace, Template template, Map<String, String> data) {
        return template.columns().stream().filter(c -> editable(marketplace, template, data, c.key())).map(CellLocator::header).toList();
    }

    private static Cell cell(StandardFields.ColumnUse use) {
        return new Cell(use.dataKey(), label(use), -1, null);
    }

    private static String label(StandardFields.ColumnUse use) {
        return use.header() == null || use.header().isBlank() ? use.dataKey() : use.header().strip();
    }

    private static String header(TemplateColumn column) {
        return column.header() == null || column.header().isBlank() ? column.key() : column.header().strip();
    }
}
