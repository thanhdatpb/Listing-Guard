package com.thanhdatpb.listingguard.api.workspace.bulk;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.State;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Exposure;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The records of the bulk fixes (ADR-073 §5, §6): the operation a person chose, what it would do to each row, and what that comes to. */
public final class BulkModels {

    /** The codes of refusals that a page treats on their own way (each is also the end of a message key, {@code workspace.error.<code>}). */
    public static final String APPLIED = "bulk.applied";
    public static final String BUSY = "bulk.busy";
    public static final String EMPTY = "bulk.empty";
    public static final String GONE = "bulk.gone";

    private BulkModels() {
    }

    public enum Operation {
        /** a phrase replaced by another */
        REPLACE,
        /** a phrase removed */
        DELETE,
        /** a value put into an empty column the template requires */
        FILL,
        /** the fix a rule of the ruleset proposes and has verified (ADR-014) */
        SUGGESTION;

        public static Operation parse(String text) {
            for (Operation operation : values()) {
                if (operation.name().equalsIgnoreCase(text)) {
                    return operation;
                }
            }
            return null;
        }
    }

    /**
     * What a person chose.
     *
     * @param columns for a phrase: the headers of the columns to look in; empty means the cells the group's findings are in
     * @param column  for FILL: the header of the column to fill
     * @param ruleId  for SUGGESTION: the rule whose fix is applied
     */
    public record Spec(Operation operation, String find, String replacement, boolean wholeWord, boolean ignoreCase, List<String> columns, String column,
                       String ruleId) {

        public Spec {
            columns = columns == null ? List.of() : List.copyOf(columns);
        }
    }

    /** A listing the operation looks at, with the fields of the findings of its group (empty for a selection from the list). */
    public record Target(UUID listingId, Set<String> fields) {
    }

    /** The whole request of a preview: the project, the group it was opened from (null for a selection), the listings and the operation. */
    public record Request(UUID projectId, Kind groupKind, String groupKey, List<Target> targets, Spec spec) {

        public Request {
            targets = List.copyOf(targets);
        }
    }

    /** One cell before and after. */
    public record CellChange(String key, String header, String before, String after) {
    }

    public enum RowStatus {
        /** the operation changes it */
        CHANGE,
        /** the operation finds nothing to change in it */
        SAME,
        /** the new text cannot be a listing (a cell too long) */
        INVALID,
        /** the person may not change its set */
        FORBIDDEN
    }

    /**
     * What the operation would do to one listing, with the test of the new text.
     *
     * @param reason     a code of why nothing changes, or why the new text cannot be saved
     * @param result     the state the new text would have; null when nothing changes
     * @param remaining  the findings the new text would have (INFO left out)
     * @param fresh      the findings the new text has and the stored result of the old text does not
     */
    public record PlanRow(UUID listingId, UUID accountId, String accountName, String sku, String family, UUID rootId, ListingStatus rootStatus, UUID ownerId,
                          boolean parent, long version, String contentHash, boolean exported, Map<String, String> typed, List<CellChange> cells, RowStatus status,
                          String reason, State result, int errors, int warnings, int remaining, List<NewFinding> fresh) {

        public boolean changes() {
            return status == RowStatus.CHANGE;
        }

        public boolean clean() {
            return changes() && remaining == 0 && result != State.INCOMPLETE;
        }

        /** The new text has no finding, but not every check could run on it: it is not said to be clean. */
        public boolean incomplete() {
            return changes() && remaining == 0 && result == State.INCOMPLETE;
        }

        /** What tells one set from another. */
        public String unit() {
            return accountId + "|" + family;
        }
    }

    /** Everything a preview made: the rows, and whether the project asks for a review. */
    public record Plan(Request request, List<PlanRow> rows, boolean reviewRequired) {

        public Plan {
            rows = List.copyOf(rows);
        }

        /** The rows that would be written: those that change and that the person left chosen. */
        public List<PlanRow> chosen(Set<UUID> excluded) {
            return rows.stream().filter(row -> row.changes() && !excluded.contains(row.listingId())).toList();
        }
    }

    /**
     * What a bulk change would do, written nowhere (ADR-073 §5). A figure that is not known for the change (a test of new text, for a change whose text is not
     * known) is -1.
     *
     * @param setsBackToDraft sets that would be drafts again (waiting for review, or ready to export)
     * @param setsToApprove   approved, exported or live sets whose changed rows would have to be approved again
     * @param rowsToExport    rows that were exported and would need to be exported again
     * @param excludedSets    sets the person may not change, left out
     * @param unchanged       rows the change finds nothing to do in
     * @param sample          the first rows that change, cell by cell
     */
    public record Impact(int sets, int rows, int children, Map<Exposure, Integer> setsByExposure, Map<Exposure, Integer> rowsByExposure, int clean,
                         int incomplete, int withFindings, int rowsWithNew, int setsBackToDraft, int setsToApprove, int rowsToExport, int excludedSets, int unchanged,
                         List<Sample> sample) {

        /** The impact of the rows of a plan the person left chosen. */
        public static Impact of(Plan plan, Set<UUID> excluded, int sampleRows) {
            List<PlanRow> rows = plan.chosen(excluded);
            Map<String, PlanRow> units = new LinkedHashMap<>();
            Map<Exposure, Integer> rowsBy = new EnumMap<>(Exposure.class);
            int children = 0;
            int clean = 0;
            int incomplete = 0;
            int dirty = 0;
            int fresh = 0;
            int exported = 0;
            for (PlanRow row : rows) {
                units.putIfAbsent(row.unit(), row);
                rowsBy.merge(Exposure.of(row.rootStatus()), 1, Integer::sum);
                children += row.parent() ? 0 : 1;
                if (row.clean()) {
                    clean++;
                } else if (row.incomplete()) {
                    incomplete++;
                } else {
                    dirty++;
                }
                fresh += row.fresh().isEmpty() ? 0 : 1;
                exported += row.exported() ? 1 : 0;
            }
            Map<Exposure, Integer> setsBy = new EnumMap<>(Exposure.class);
            int back = 0;
            int approve = 0;
            for (PlanRow unit : units.values()) {
                setsBy.merge(Exposure.of(unit.rootStatus()), 1, Integer::sum);
                if (unit.rootStatus() == ListingStatus.IN_REVIEW && plan.reviewRequired()
                        || unit.rootStatus() == ListingStatus.READY_TO_EXPORT && !plan.reviewRequired()) {
                    back++;
                } else if (plan.reviewRequired() && (unit.rootStatus() == ListingStatus.APPROVED || unit.rootStatus() == ListingStatus.EXPORTED
                        || unit.rootStatus() == ListingStatus.LIVE)) {
                    approve++;
                }
            }
            Set<String> forbidden = new LinkedHashSet<>();
            plan.rows().stream().filter(row -> row.status() == RowStatus.FORBIDDEN).forEach(row -> forbidden.add(row.unit()));
            int unchanged = (int) plan.rows().stream().filter(row -> row.status() == RowStatus.SAME).count();
            List<Sample> sample = rows.stream().limit(sampleRows)
                    .map(row -> new Sample(row.listingId(), row.sku(), row.accountName(), row.cells(), row.clean(), row.incomplete(), row.remaining())).toList();
            return new Impact(units.size(), rows.size(), children, setsBy, rowsBy, clean, incomplete, dirty, fresh, back, approve, exported, forbidden.size(), unchanged,
                    sample);
        }
    }

    /** One line of the sample of an impact; {@code remaining} is -1 where the new text is not tested. */
    public record Sample(UUID listingId, String sku, String accountName, List<CellChange> cells, boolean clean, boolean incomplete, int remaining) {
    }
}
