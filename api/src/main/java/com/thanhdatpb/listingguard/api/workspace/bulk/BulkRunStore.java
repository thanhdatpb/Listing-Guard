package com.thanhdatpb.listingguard.api.workspace.bulk;

import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * The runs of the bulk fixes and their rows (V70, ADR-073 §6), and the marks they leave on the history of the listings and on the saves of the families. Every
 * statement starts from {@code client_id = ?}. No cell of a listing is kept here.
 */
@Repository
@QueueEnabled
public class BulkRunStore {

    public static final String CHANGED = "CHANGED";
    public static final String SKIPPED = "SKIPPED";

    /** One run. */
    public record Run(UUID id, UUID projectId, String operation, String find, String replacement, boolean wholeWord, boolean ignoreCase, String column,
                      String ruleId, String groupKey, UUID createdBy, Instant createdAt, Instant undoUntil, String status, int sets, int rows, int clean,
                      int withFindings, int skipped, UUID undoneBy, Instant undoneAt, int restored) {

        public boolean undone() {
            return "UNDONE".equals(status);
        }
    }

    /** One row of a run, with where the listing is now. */
    public record Row(UUID listingId, UUID rootId, String sku, String accountName, String outcome, String skipReason, Long beforeVersion, String afterHash,
                      String result, int errors, int warnings, int newFindings, String undoOutcome, boolean deleted) {
    }

    private static final RowMapper<Run> RUN = (rs, n) -> new Run(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("operation"),
            rs.getString("find_text"), rs.getString("replace_text"), rs.getBoolean("whole_word"), rs.getBoolean("ignore_case"), rs.getString("column_name"),
            rs.getString("rule_id"), rs.getString("group_key"), rs.getObject("created_by", UUID.class), instant(rs.getObject("created_at", OffsetDateTime.class)),
            instant(rs.getObject("undo_until", OffsetDateTime.class)), rs.getString("status"), rs.getInt("sets_changed"), rs.getInt("rows_changed"),
            rs.getInt("rows_clean"), rs.getInt("rows_findings"), rs.getInt("rows_skipped"), rs.getObject("undone_by", UUID.class),
            instant(rs.getObject("undone_at", OffsetDateTime.class)), rs.getInt("rows_restored"));

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public BulkRunStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    public void create(UUID clientId, UUID id, UUID projectId, BulkModels.Spec spec, String groupKey, UUID by, Instant undoUntil) {
        jdbc.update("INSERT INTO workspace_bulk_run (id, client_id, project_id, operation, find_text, replace_text, whole_word, ignore_case, column_name, rule_id, "
                        + "group_key, created_by, created_at, undo_until) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, clientId, projectId,
                spec.operation().name(), cut(spec.find(), 300), cut(spec.replacement(), 2000), spec.wholeWord(), spec.ignoreCase(), cut(spec.column(), 255),
                cut(spec.ruleId(), 64), cut(groupKey, 255), by, now(), Timestamp.from(undoUntil));
    }

    private static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }

    public void changed(UUID clientId, UUID runId, UUID listingId, UUID rootId, long beforeVersion, String afterHash, String result, int errors, int warnings,
                        int fresh) {
        jdbc.update("INSERT INTO workspace_bulk_run_row (client_id, run_id, listing_id, root_listing_id, outcome, before_version, after_hash, result, errors, "
                + "warnings, new_findings) VALUES (?, ?, ?, ?, 'CHANGED', ?, ?, ?, ?, ?, ?)", clientId, runId, listingId, rootId, beforeVersion, afterHash, result,
                errors, warnings, fresh);
    }

    /** A listing the run left alone, and why. A listing that was already written by the run keeps its row. */
    public void skipped(UUID clientId, UUID runId, UUID listingId, UUID rootId, String reason) {
        jdbc.update("INSERT INTO workspace_bulk_run_row (client_id, run_id, listing_id, root_listing_id, outcome, skip_reason) SELECT ?, ?, l.id, ?, 'SKIPPED', ? "
                + "FROM workspace_listing l WHERE l.id = ? AND l.client_id = ? ON CONFLICT (run_id, listing_id) DO NOTHING", clientId, runId, rootId, reason,
                listingId, clientId);
    }

    /** Counts what the run came to from its rows. */
    public void finish(UUID clientId, UUID runId) {
        jdbc.update("UPDATE workspace_bulk_run r SET rows_changed = f.changed, rows_clean = f.clean, rows_findings = f.dirty, rows_skipped = f.skipped, "
                + "sets_changed = f.sets FROM (SELECT count(*) FILTER (WHERE outcome = 'CHANGED') AS changed, count(*) FILTER (WHERE outcome = 'CHANGED' AND "
                + "result = 'CLEAN') AS clean, count(*) FILTER (WHERE outcome = 'CHANGED' AND result <> 'CLEAN' AND (result <> 'INCOMPLETE' OR errors + warnings > 0)) "
                + "AS dirty, count(*) FILTER (WHERE outcome = 'SKIPPED') AS skipped, count(DISTINCT root_listing_id) FILTER (WHERE outcome = 'CHANGED') AS sets FROM workspace_bulk_run_row WHERE client_id = ? "
                + "AND run_id = ?) f WHERE r.id = ? AND r.client_id = ?", clientId, runId, runId, clientId);
    }

    /** Removes a run that wrote nothing: nothing of it is worth keeping. */
    public void discard(UUID clientId, UUID runId) {
        jdbc.update("DELETE FROM workspace_bulk_run WHERE id = ? AND client_id = ?", runId, clientId);
    }

    /** Marks every history entry these listings got after these versions as written by the run (the caller holds the lock of the account and its transaction). */
    public void tagHistory(UUID clientId, UUID runId, Map<UUID, Long> versionsBefore) {
        if (versionsBefore.isEmpty()) {
            return;
        }
        UUID[] ids = versionsBefore.keySet().toArray(UUID[]::new);
        Long[] versions = new Long[ids.length];
        for (int i = 0; i < ids.length; i++) {
            versions[i] = versionsBefore.get(ids[i]);
        }
        jdbc.update("UPDATE workspace_listing_history h SET bulk_run_id = ? FROM unnest(?::uuid[], ?::bigint[]) AS v(listing_id, version) WHERE h.client_id = ? "
                + "AND h.listing_id = v.listing_id AND h.version > v.version AND h.bulk_run_id IS NULL", runId, ids, versions, clientId);
    }

    /** The versions of a listing that a bulk fix or its undo wrote, each with the run. */
    public Map<Long, UUID> runsByVersion(UUID clientId, UUID listingId) {
        Map<Long, UUID> runs = new java.util.HashMap<>();
        jdbc.query("SELECT version, bulk_run_id FROM workspace_listing_history WHERE client_id = ? AND listing_id = ? AND bulk_run_id IS NOT NULL",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> runs.put(rs.getLong("version"), rs.getObject("bulk_run_id", UUID.class)),
                clientId, listingId);
        return runs;
    }

    public Optional<Run> find(UUID clientId, UUID id) {
        return jdbc.query("SELECT * FROM workspace_bulk_run WHERE id = ? AND client_id = ?", RUN, id, clientId).stream().findFirst();
    }

    /** The newest runs of these projects. */
    public List<Run> recent(UUID clientId, Collection<UUID> projectIds, int limit) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT * FROM workspace_bulk_run WHERE client_id = ? AND project_id = ANY (?) ORDER BY created_at DESC, id LIMIT ?", RUN, clientId,
                projectIds.toArray(UUID[]::new), limit);
    }

    /** The rows of a run, with the SKU and the account of each listing, in the order of account and SKU. */
    public List<Row> rows(UUID clientId, UUID runId) {
        return jdbc.query("SELECT r.*, l.sku, a.name AS account_name, l.deleted_at IS NOT NULL AS deleted FROM workspace_bulk_run_row r JOIN workspace_listing l "
                + "ON l.id = r.listing_id AND l.client_id = r.client_id JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE r.client_id = ? AND r.run_id = ? ORDER BY a.name, l.sku", (rs, n) -> new Row(rs.getObject("listing_id", UUID.class),
                rs.getObject("root_listing_id", UUID.class), rs.getString("sku"), rs.getString("account_name"), rs.getString("outcome"), rs.getString("skip_reason"),
                (Long) rs.getObject("before_version"), rs.getString("after_hash") == null ? null : rs.getString("after_hash").strip(), rs.getString("result"),
                rs.getInt("errors"), rs.getInt("warnings"), rs.getInt("new_findings"), rs.getString("undo_outcome"), rs.getBoolean("deleted")), clientId, runId);
    }

    public void undoOutcome(UUID clientId, UUID runId, UUID listingId, String outcome) {
        jdbc.update("UPDATE workspace_bulk_run_row SET undo_outcome = ? WHERE client_id = ? AND run_id = ? AND listing_id = ? AND outcome = 'CHANGED'", outcome,
                clientId, runId, listingId);
    }

    /** Takes a run for its undo: true once, when it was applied and its time is not over. */
    public boolean claimUndo(UUID clientId, UUID runId, UUID by) {
        return jdbc.update("UPDATE workspace_bulk_run SET status = 'UNDONE', undone_by = ?, undone_at = ? WHERE id = ? AND client_id = ? AND status = 'APPLIED' "
                + "AND undo_until >= ?", by, now(), runId, clientId, now()) == 1;
    }

    public void restored(UUID clientId, UUID runId) {
        jdbc.update("UPDATE workspace_bulk_run SET rows_restored = (SELECT count(*) FROM workspace_bulk_run_row WHERE client_id = ? AND run_id = ? "
                + "AND undo_outcome = 'RESTORED') WHERE id = ? AND client_id = ?", clientId, runId, runId, clientId);
    }

    public void saveOf(UUID clientId, UUID familySaveId, UUID runId) {
        jdbc.update("UPDATE workspace_family_save SET bulk_run_id = ? WHERE id = ? AND client_id = ?", runId, familySaveId, clientId);
    }

    /** The ids of the sets of a run that changed, for the export of what changed. */
    public List<UUID> changedSets(UUID clientId, UUID runId) {
        return new ArrayList<>(jdbc.queryForList("SELECT DISTINCT root_listing_id FROM workspace_bulk_run_row WHERE client_id = ? AND run_id = ? "
                + "AND outcome = 'CHANGED'", UUID.class, clientId, runId));
    }
}
