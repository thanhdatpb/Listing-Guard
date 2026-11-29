package com.thanhdatpb.listingguard.api.workspace.requirements;

import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Level;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.ListSource;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.MatchedBy;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The records of the template requirements (ADR-071, V68). Nothing here is the text of a listing. */
public final class RequirementModels {

    private RequirementModels() {
    }

    /** Where the level in force came from: the file, or a person's mark with a reason. */
    public enum Source {
        READ, MANUAL
    }

    /** How the file was read: {@code READ}, {@code NO_FILE} (the template has no workbook) or {@code FAILED} (the workbook could not be read). */
    public enum Status {
        READ, NO_FILE, FAILED
    }

    /**
     * One column of a template that has a level or a list. {@code level} is null when the file does not say and no person did; {@code fileLevel} and
     * {@code rawText} are what the file said (kept under a manual mark); {@code validValues} is null when the column has no list.
     */
    public record Row(String columnKey, int columnIndex, Level level, Source source, String rawText, Level fileLevel, MatchedBy matchedBy,
                      String definitionSheet, boolean appliesToParent, List<String> validValues, ListSource valuesSource, String valuesSheet,
                      String reason, boolean needsConfirm, Integer carriedFrom, UUID updatedBy, Instant updatedAt) {

        public Row {
            validValues = validValues == null ? null : List.copyOf(validValues);
        }

        public boolean manual() {
            return source == Source.MANUAL;
        }

        public boolean hasList() {
            return validValues != null;
        }

    }

    /**
     * How much of a template file was understood (the bar of the tab). {@code unmatched} are the columns no definition row was tied to, {@code unknown} those whose
     * word is not a known level; the tab says "unclear" for both.
     */
    public record Coverage(Status status, int columns, int withLevel, int unmatched, int unknown, int withList, String definitionSheet,
                           String validValuesSheet, int definitionNames, List<String> unmatchedNames, List<String> unreadableLists, Instant readAt) {

        public Coverage {
            unmatchedNames = List.copyOf(unmatchedNames);
            unreadableLists = List.copyOf(unreadableLists);
        }

        public boolean hasDefinition() {
            return definitionSheet != null;
        }

        /** The columns the tab says are unclear: no definition, or a word of no known level. */
        public int unclear() {
            return unmatched + unknown;
        }

        /** True when the file was read and every column has a level and every list the file declares was read. */
        public boolean complete() {
            return status == Status.READ && columns > 0 && unmatched == 0 && unknown == 0 && unreadableLists.isEmpty();
        }
    }

    /** What the tab, the audit and the gate read of a template: the version of its requirements, the coverage and a row for each column that has one. */
    public record Snapshot(UUID templateId, int version, Coverage coverage, Map<String, Row> rows, Instant updatedAt, UUID updatedBy,
                           Map<UUID, String> people) {

        public Snapshot {
            rows = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(rows));
            people = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(people));
        }

        /** A snapshot with no names of people (the one a write returns before it is read back). */
        public Snapshot(UUID templateId, int version, Coverage coverage, Map<String, Row> rows, Instant updatedAt, UUID updatedBy) {
            this(templateId, version, coverage, rows, updatedAt, updatedBy, Map.of());
        }

        public Row row(String columnKey) {
            return rows.get(columnKey);
        }
    }

    /** One line of the history. */
    public record Event(long id, String kind, String columnKey, Level from, Level to, String reason, int version, UUID by, Instant at) {
    }
}
