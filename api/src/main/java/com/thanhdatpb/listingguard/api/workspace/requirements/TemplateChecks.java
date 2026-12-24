package com.thanhdatpb.listingguard.api.workspace.requirements;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Row;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Snapshot;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The three rules of the pack {@code template-requirements} (ADR-071 §5), as one function of a listing and the requirements of its template. The background audit
 * and the test of unsaved text both call it, so they cannot disagree; the gate and the export read what the audit stored.
 *
 * <ul>
 * <li>{@code template_required_missing}: a column the template requires is empty in a child or in a listing of its own. A PARENT row is not checked unless the
 * column was marked "also applies to the parent" (a parent of Amazon does not need every column of a child: not verified).</li>
 * <li>{@code template_invalid_value}: the value is not in the column's list of valid values. Every row, parent too, when it has a value. The comparison is
 * {@link TemplateRequirements#invalid}, the function the export uses.</li>
 * <li>{@code template_conditional_review}: a column the template requires only under a condition is empty: a reminder, off unless a project turns it on.</li>
 * </ul>
 *
 * RECOMMENDED and OPTIONAL columns make no finding. Only the facts about the template are written into a finding, never the text of a listing.
 */
public final class TemplateChecks {

    private TemplateChecks() {
    }

    /**
     * @param levelOf the level a rule has in the listing's project: its id to a level, or null when the rule is off
     * @return the findings, in the order of the template's columns; no span (a cell is not a stretch of text)
     */
    public static List<NewFinding> evaluate(Snapshot snapshot, Template template, Listing listing, Function<String, Level> levelOf) {
        List<NewFinding> found = new ArrayList<>();
        Level missing = levelOf.apply(TemplateFinding.REQUIRED_MISSING);
        Level invalid = levelOf.apply(TemplateFinding.INVALID_VALUE);
        Level review = levelOf.apply(TemplateFinding.CONDITIONAL_REVIEW);
        if (missing == null && invalid == null && review == null) {
            return found;
        }
        Map<String, Integer> columnsOfTarget = new HashMap<>();
        template.mapping().targets().values().forEach(target -> columnsOfTarget.merge(target, 1, Integer::sum));
        Map<String, TemplateColumn> columns = new HashMap<>();
        template.columns().forEach(column -> columns.put(column.key(), column));
        List<Row> rows = new ArrayList<>(snapshot.rows().values());
        rows.sort(java.util.Comparator.comparingInt(Row::columnIndex));
        boolean parent = listing.role() == ListingRole.PARENT;
        for (Row row : rows) {
            TemplateColumn column = columns.get(row.columnKey());
            if (column == null) {
                continue;
            }
            String value = listing.data().get(row.columnKey());
            boolean blank = value == null || value.isBlank();
            String field = fieldOf(template, column, columnsOfTarget);
            boolean checked = !parent || row.appliesToParent();
            if (blank && checked && row.level() == TemplateRequirements.Level.REQUIRED && missing != null) {
                found.add(finding(TemplateFinding.REQUIRED_MISSING, missing, field, snapshot, template, column, row, null));
            } else if (blank && checked && row.level() == TemplateRequirements.Level.CONDITIONAL && review != null) {
                found.add(finding(TemplateFinding.CONDITIONAL_REVIEW, review, field, snapshot, template, column, row, null));
            } else if (!blank && row.hasList() && invalid != null && TemplateRequirements.invalid(row.validValues(), value)) {
                found.add(finding(TemplateFinding.INVALID_VALUE, invalid, field, snapshot, template, column, row, row.valuesSource() == null ? null : row.valuesSource().name()));
            }
        }
        return found;
    }

    /**
     * The part of a listing the requirements of its template look at, for the input hash of its audit (ADR-071): its role and the stripped value of each column
     * that has a level that is checked or a list of valid values. The standard fields are in the hash already; a column without a standard field is not, and a
     * listing whose only change is such a column must be audited again. Null when the template has no such column, so the hash is the one it always was.
     */
    public static String signature(Snapshot snapshot, Listing listing) {
        StringBuilder text = new StringBuilder();
        List<Row> rows = new ArrayList<>(snapshot.rows().values());
        rows.sort(java.util.Comparator.comparingInt(Row::columnIndex));
        for (Row row : rows) {
            boolean checked = row.level() == TemplateRequirements.Level.REQUIRED || row.level() == TemplateRequirements.Level.CONDITIONAL || row.hasList();
            if (!checked) {
                continue;
            }
            String value = listing.data().get(row.columnKey());
            text.append(row.columnIndex()).append('=').append(value == null ? "" : value.strip()).append('\u0002');
        }
        return text.isEmpty() ? null : listing.role().name() + '\u0003' + text;
    }

    /**
     * The field a finding of a column is under: the standard field the column was given when exactly one column has it (so the finding sits with the other findings
     * of that field and with the legacy {@code required_fields}), else {@code col:<index>}.
     */
    static String fieldOf(Template template, TemplateColumn column, Map<String, Integer> columnsOfTarget) {
        String target = template.mapping().targets().get(column.key());
        if (target != null && columnsOfTarget.getOrDefault(target, 0) == 1) {
            return target;
        }
        return "col:" + column.index();
    }

    private static NewFinding finding(String rule, Level level, String field, Snapshot snapshot, Template template, TemplateColumn column, Row row, String listFrom) {
        String header = column.header() == null || column.header().isBlank() ? column.key() : column.header().strip();
        if (header.length() > 120) {
            header = header.substring(0, 120);
        }
        boolean invalidRule = TemplateFinding.INVALID_VALUE.equals(rule);
        // the level of a column is the word of the file or the mark of a person; the list of valid values is always the file's
        boolean manual = !invalidRule && row.manual();
        TemplateFinding facts = new TemplateFinding(rule, header, template.sourceFileName(), template.version(),
                invalidRule ? row.valuesSheet() : row.definitionSheet(), invalidRule ? null : row.rawText(),
                manual ? snapshot.people().getOrDefault(row.updatedBy(), "?") : null, manual ? row.reason() : null, listFrom);
        return new NewFinding(TemplateFinding.PACK, rule, level, Source.RULE, field, null, null, null, null, null, null, null, facts.encode(), null, false).about(column.key());
    }
}
