package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Which cells a partial update writes (ADR-101): the cells that say which row it is and what is asked, the columns the Data Definitions require for it, and the
 * cells that differ from the version of the last export. Every other cell stays blank. Pure; not verified with a real upload.
 */
public final class ChangedCells {

    private ChangedCells() {
    }

    /** The value of the operation column that asks for a partial update, as the template's own list writes it; null when the list has none. Never guessed. */
    public static String partialValue(Template template, TemplateRequirements.Report report, StandardTargets targets) {
        String operation = WorkspaceExports.operationKey(template);
        return template.columns().stream().filter(c -> c.key().equals(operation)).findFirst()
                .map(c -> report.lists().get(c.index()))
                .flatMap(list -> list.values().stream().filter(targets::isPartialUpdateValue).findFirst())
                .orElse(null);
    }

    /** The columns written whether or not they changed: the key columns, and the columns the definition sheet requires for every row or for a partial update. */
    public static Set<String> always(Template template, TemplateRequirements.Report report, StandardTargets targets) {
        Set<Integer> required = new LinkedHashSet<>();
        report.requirements().stream()
                .filter(r -> r.level() == TemplateRequirements.Level.REQUIRED || requiredForPartial(r.raw()))
                .forEach(r -> required.add(r.column()));
        Set<String> keys = new LinkedHashSet<>();
        for (TemplateColumn column : template.columns()) {
            if (required.contains(column.index()) || targets.isKeyColumn(template.mapping().targets().get(column.key()), column.key())) {
                keys.add(column.key());
            }
        }
        return keys;
    }

    private static boolean requiredForPartial(String word) {
        String clean = word == null ? "" : word.toLowerCase(Locale.ROOT);
        return clean.contains("required") && clean.contains("partial") && !clean.contains("not required");
    }

    /** The columns of the template whose value is not the one of {@code before}. A missing cell and an empty one are the same. */
    public static Set<String> changed(Template template, Map<String, String> now, Map<String, String> before) {
        Set<String> keys = new LinkedHashSet<>();
        for (TemplateColumn column : template.columns()) {
            if (!Objects.equals(text(now.get(column.key())), text(before.get(column.key())))) {
                keys.add(column.key());
            }
        }
        return keys;
    }

    /** How many of these cells were emptied: a blank cell of a partial update leaves the old value on the marketplace, so the person is told. */
    public static int cleared(Set<String> changed, Map<String, String> now) {
        return (int) changed.stream().filter(key -> text(now.get(key)).isEmpty()).count();
    }

    private static String text(String value) {
        return value == null ? "" : value.replace("\r\n", "\n");
    }
}
