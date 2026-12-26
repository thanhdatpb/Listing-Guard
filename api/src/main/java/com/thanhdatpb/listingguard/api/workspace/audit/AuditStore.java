package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.AccountRun;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.AlertRow;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.AuditView;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.Progress;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.Run;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StateCounts;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Reason;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.RunStatus;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.State;
import java.sql.Array;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The queue, the history and the latest results of the background audit (ADR-061, V58). Every statement that reads or writes a client's data
 * starts from {@code client_id = ?}; a listing, a run or a finding of another client is simply not found. The queue is the table
 * {@code workspace_audit_run}: a row is taken with {@code FOR UPDATE SKIP LOCKED} and kept with a lease, so a run whose worker died is taken again.
 */
@Repository
@AuditEnabled
public class AuditStore {

    /** A run that has been taken this many times and still has no end is given up: it kills its worker. */
    static final int MAX_ATTEMPTS = 5;

    private static final String RUN_COLUMNS = "id, client_id, account_id, reason, status, listing_ids, requested_by, total, done, skipped, failed, "
            + "new_risks, new_risk_listings, note_code, attempts, context_key, catalog_version, watchlist_version, watchlist_revision, "
            + "ruleset_versions, created_at, started_at, finished_at";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final VerdictFingerprints verdicts;
    private final RowMapper<Run> runMapper = (rs, n) -> {
        Array ids = rs.getArray("listing_ids");
        List<UUID> listingIds = null;
        if (ids != null) {
            listingIds = new ArrayList<>();
            for (Object id : (Object[]) ids.getArray()) {
                listingIds.add((UUID) id);
            }
        }
        return new Run(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class), rs.getObject("account_id", UUID.class),
                Reason.valueOf(rs.getString("reason")), RunStatus.valueOf(rs.getString("status")), listingIds,
                rs.getObject("requested_by", UUID.class), rs.getInt("total"), rs.getInt("done"), rs.getInt("skipped"), rs.getInt("failed"),
                rs.getInt("new_risks"), rs.getInt("new_risk_listings"), rs.getString("note_code"), rs.getInt("attempts"),
                rs.getString("context_key"), rs.getString("catalog_version"), rs.getString("watchlist_version"),
                (Long) rs.getObject("watchlist_revision"), rs.getString("ruleset_versions"), instant(rs.getObject("created_at", OffsetDateTime.class)),
                instant(rs.getObject("started_at", OffsetDateTime.class)), instant(rs.getObject("finished_at", OffsetDateTime.class)));
    };
    /** Whether the pictures of the listing of audit {@code a}, or what was read from them, changed since it was made (ADR-104). */
    private static final String PICTURES_CHANGED = "(a.readings_hash IS DISTINCT FROM (SELECT ml.readings_hash FROM workspace_listing ml "
            + "WHERE ml.id = a.listing_id AND ml.client_id = a.client_id)) AS pictures_changed";

    private final RowMapper<StoredAudit> auditMapper = (rs, n) -> new StoredAudit(rs.getObject("listing_id", UUID.class),
            rs.getObject("client_id", UUID.class), rs.getObject("account_id", UUID.class), rs.getObject("run_id", UUID.class),
            State.valueOf(rs.getString("state")), rs.getString("input_hash").strip(), rs.getString("analysis_version").strip(),
            rs.getString("rules_analysis"), rs.getString("trademark_analysis"), rs.getBoolean("trademark_ran"), rs.getLong("listing_version"),
            rs.getString("catalog_version"), rs.getString("watchlist_version"), rs.getInt("error_count"), rs.getInt("warning_count"),
            rs.getInt("new_count"), instant(rs.getObject("audited_at", OffsetDateTime.class)),
            instant(rs.getObject("alerted_at", OffsetDateTime.class)), instant(rs.getObject("ack_at", OffsetDateTime.class)),
            rs.getString("trademark_reason") == null ? null : AuditTypes.TrademarkReason.valueOf(rs.getString("trademark_reason")),
            (Integer) rs.getObject("rule_profile_version"), (Integer) rs.getObject("template_requirements_version"),
            rs.getString("readings_hash"), rs.getBoolean("pictures_changed"));

    public AuditStore(JdbcTemplate jdbc, TransactionTemplate transactions, Clock clock) {
        this.jdbc = jdbc;
        this.verdicts = new VerdictFingerprints(jdbc);
        this.transactions = transactions;
        this.clock = clock;
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    // ------------------------------------------------------------------ the queue

    /** An audit found current for this version of a listing holds for its content, so the list of listings does not call it unchecked (ADR-096). */
    public void confirmContent(UUID clientId, UUID listingId, long version) {
        jdbc.update("UPDATE workspace_listing_audit a SET content_hash = l.content_hash FROM workspace_listing l WHERE a.listing_id = ? AND a.client_id = ? "
                + "AND l.id = a.listing_id AND l.client_id = a.client_id AND l.version = ? AND a.content_hash IS DISTINCT FROM l.content_hash",
                listingId, clientId, version);
    }

    /** An explicitly queued or retried run supersedes proof for the listing rows it covers. */
    public void invalidateVerification(UUID clientId, UUID accountId, Collection<UUID> listingIds) {
        jdbc.update("""
                UPDATE workspace_listing_audit SET trademark_verification_key = NULL
                WHERE client_id = ? AND account_id = ? AND trademark_verification_key IS NOT NULL
                  AND (? OR listing_id = ANY (?))
                """, ps -> {
            ps.setObject(1, clientId);
            ps.setObject(2, accountId);
            ps.setBoolean(3, listingIds == null);
            ps.setArray(4, ps.getConnection().createArrayOf("uuid", listingIds == null ? new UUID[0] : listingIds.toArray()));
        });
    }

    /**
     * Puts a run in the queue. Runs of one account that wait are merged: a request for the whole account widens a waiting run to the whole
     * account, a request for some listings adds them to a waiting run (or does nothing when that run already covers the account). A run
     * that is working is left alone: the new request waits behind it.
     *
     * @param listingIds the listings to audit, or null for every live listing of the account
     * @return the run that will do it
     */
    public UUID enqueue(UUID clientId, UUID accountId, Reason reason, Collection<UUID> listingIds, UUID requestedBy) {
        return enqueue(clientId, accountId, reason, listingIds, requestedBy, null, null);
    }

    /** Enqueue a background observation once, even when multiple application processes observe it. */
    boolean enqueueDrift(UUID clientId, UUID accountId, Reason reason, Collection<UUID> listingIds, UUID observedFinished, AuditContexts.Context target) {
        return enqueue(clientId, accountId, reason, listingIds, null, observedFinished, target) != null;
    }

    private UUID enqueue(UUID clientId, UUID accountId, Reason reason, Collection<UUID> listingIds, UUID requestedBy,
                         UUID observedFinished, AuditContexts.Context target) {
        return transactions.execute(status -> {
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {
            }, "workspace-audit:" + accountId);
            if (target != null && (hasOpenRun(clientId, accountId)
                    || !java.util.Objects.equals(observedFinished, lastFinished(clientId, accountId).map(Run::id).orElse(null)))) {
                return null;
            }
            invalidateVerification(clientId, accountId, listingIds);
            List<Run> waiting = jdbc.query("SELECT " + RUN_COLUMNS + " FROM workspace_audit_run WHERE client_id = ? AND account_id = ? "
                    + "AND status = 'QUEUED' ORDER BY created_at LIMIT 1", runMapper, clientId, accountId);
            if (!waiting.isEmpty()) {
                Run run = waiting.get(0);
                if (listingIds == null && run.listingIds() != null) {
                    jdbc.update("UPDATE workspace_audit_run SET listing_ids = NULL WHERE id = ? AND client_id = ?", run.id(), clientId);
                } else if (listingIds != null && run.listingIds() != null) {
                    Set<UUID> merged = new LinkedHashSet<>(run.listingIds());
                    merged.addAll(listingIds);
                    jdbc.update("UPDATE workspace_audit_run SET listing_ids = ? WHERE id = ? AND client_id = ?", (PreparedStatementSetter) ps -> {
                        ps.setArray(1, ps.getConnection().createArrayOf("uuid", merged.toArray()));
                        ps.setObject(2, run.id());
                        ps.setObject(3, clientId);
                    });
                }
                return run.id();
            }
            UUID id = UUID.randomUUID();
            jdbc.update(con -> {
                var ps = con.prepareStatement("INSERT INTO workspace_audit_run (id, client_id, account_id, reason, status, listing_ids, requested_by, "
                        + "created_at, context_key, catalog_version, watchlist_version) VALUES (?, ?, ?, ?, 'QUEUED', ?, ?, ?, ?, ?, ?)");
                ps.setObject(1, id);
                ps.setObject(2, clientId);
                ps.setObject(3, accountId);
                ps.setString(4, reason.name());
                ps.setArray(5, listingIds == null ? null : con.createArrayOf("uuid", new LinkedHashSet<>(listingIds).toArray()));
                ps.setObject(6, requestedBy);
                ps.setTimestamp(7, ts(clock.instant()));
                ps.setString(8, target == null ? null : target.runKey());
                ps.setString(9, target == null ? null : target.catalogVersion());
                ps.setString(10, target == null ? null : target.watchlistVersion());
                return ps;
            });
            return id;
        });
    }

    /**
     * Takes the oldest run that waits, or whose worker stopped keeping its lease, and reserves it for {@code lease}. One account has one run
     * working at a time. A run taken {@value #MAX_ATTEMPTS} times without an end is given up first.
     */
    public Optional<Run> claim(Duration lease) {
        jdbc.update("UPDATE workspace_audit_run SET status = 'FAILED', note_code = 'attempts', finished_at = now() WHERE status = 'RUNNING' "
                + "AND lease_until < now() AND attempts >= ?", MAX_ATTEMPTS);
        return jdbc.query("UPDATE workspace_audit_run r SET status = 'RUNNING', started_at = COALESCE(r.started_at, now()), "
                + "lease_until = now() + (? * interval '1 millisecond'), attempts = r.attempts + 1 "
                + "WHERE r.id = (SELECT c.id FROM workspace_audit_run c WHERE (c.status = 'QUEUED' OR (c.status = 'RUNNING' AND c.lease_until < now())) "
                + "AND NOT EXISTS (SELECT 1 FROM workspace_audit_run o WHERE o.account_id = c.account_id AND o.id <> c.id "
                + "AND o.status = 'RUNNING' AND o.lease_until >= now()) ORDER BY c.created_at FOR UPDATE SKIP LOCKED LIMIT 1) "
                + "RETURNING " + RUN_COLUMNS, runMapper, lease.toMillis()).stream().findFirst();
    }

    /** Writes the progress and keeps the lease. Returns false when the run is no longer this worker's (it was taken again after the lease ran out). */
    public boolean heartbeat(UUID clientId, UUID runId, Progress progress, Duration lease) {
        return jdbc.update("UPDATE workspace_audit_run SET total = ?, done = ?, skipped = ?, failed = ?, new_risks = ?, new_risk_listings = ?, "
                + "lease_until = now() + (? * interval '1 millisecond') WHERE id = ? AND client_id = ? AND status = 'RUNNING'",
                progress.total(), progress.done(), progress.skipped(), progress.failed(), progress.newRisks(), progress.newRiskListings(),
                lease.toMillis(), runId, clientId) == 1;
    }

    /** Ends a run with what it used. */
    public void finish(UUID clientId, UUID runId, Progress progress, String noteCode, String contextKey, String catalogVersion,
                       String watchlistVersion, Long watchlistRevision, String rulesetVersions) {
        jdbc.update("UPDATE workspace_audit_run SET status = 'DONE', total = ?, done = ?, skipped = ?, failed = ?, new_risks = ?, "
                + "new_risk_listings = ?, note_code = ?, context_key = ?, catalog_version = ?, watchlist_version = ?, watchlist_revision = ?, "
                + "ruleset_versions = ?, finished_at = now(), lease_until = NULL WHERE id = ? AND client_id = ?", progress.total(), progress.done(),
                progress.skipped(), progress.failed(), progress.newRisks(), progress.newRiskListings(), noteCode, contextKey, catalogVersion,
                watchlistVersion, watchlistRevision, rulesetVersions, runId, clientId);
    }

    public void fail(UUID clientId, UUID runId, String noteCode, String contextKey) {
        jdbc.update("UPDATE workspace_audit_run SET status = 'FAILED', note_code = ?, context_key = ?, finished_at = now(), lease_until = NULL "
                + "WHERE id = ? AND client_id = ?", noteCode, contextKey, runId, clientId);
    }

    /** Deletes the oldest finished runs of an account beyond {@code keep}. */
    public int prune(UUID clientId, UUID accountId, int keep) {
        return jdbc.update("DELETE FROM workspace_audit_run WHERE id IN (SELECT id FROM (SELECT id, row_number() OVER (ORDER BY created_at DESC) AS rn "
                + "FROM workspace_audit_run WHERE client_id = ? AND account_id = ? AND status IN ('DONE', 'FAILED')) ranked WHERE rn > ?)",
                clientId, accountId, keep);
    }

    public Optional<Run> run(UUID clientId, UUID runId) {
        return jdbc.query("SELECT " + RUN_COLUMNS + " FROM workspace_audit_run WHERE id = ? AND client_id = ?", runMapper, runId, clientId)
                .stream().findFirst();
    }

    /** The newest run of each seller account of the client that has one, with the account's name. */
    public List<AccountRun> latestRuns(UUID clientId) {
        return jdbc.query("SELECT DISTINCT ON (r.account_id) a.name AS account_name, a.marketplace, "
                + RUN_COLUMNS.replaceAll("(^|, )(\\w+)", "$1r.$2") + " FROM workspace_audit_run r "
                + "JOIN workspace_account a ON a.id = r.account_id AND a.client_id = r.client_id WHERE r.client_id = ? "
                + "ORDER BY r.account_id, r.created_at DESC", (rs, n) -> new AccountRun(rs.getObject("account_id", UUID.class),
                rs.getString("account_name"), rs.getString("marketplace"), runMapper.mapRow(rs, n)), clientId);
    }

    /**
     * {@code  AND <alias>.account_id IN (the accounts of these projects)} and its arguments (ADR-066), or nothing when {@code projectIds} is null. An
     * empty collection matches nothing.
     */
    static String inProjects(String alias, java.util.Collection<UUID> projectIds, List<Object> args) {
        if (projectIds == null) {
            return "";
        }
        if (projectIds.isEmpty()) {
            return " AND FALSE";
        }
        args.addAll(projectIds);
        return " AND " + alias + ".account_id IN (SELECT pa.id FROM workspace_account pa WHERE pa.client_id = " + alias + ".client_id AND pa.project_id IN ("
                + String.join(", ", java.util.Collections.nCopies(projectIds.size(), "?")) + "))";
    }

    /** The history of the client's runs of the accounts of these projects (ADR-066), newest first. */
    public List<AccountRun> history(UUID clientId, int limit, java.util.Collection<UUID> projectIds) {
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        String scope = inProjects("r", projectIds, args);
        args.add(limit);
        return jdbc.query("SELECT a.name AS account_name, a.marketplace, " + RUN_COLUMNS.replaceAll("(^|, )(\\w+)", "$1r.$2")
                + " FROM workspace_audit_run r JOIN workspace_account a ON a.id = r.account_id AND a.client_id = r.client_id "
                + "WHERE r.client_id = ?" + scope + " ORDER BY r.created_at DESC LIMIT ?", (rs, n) -> new AccountRun(rs.getObject("account_id", UUID.class),
                rs.getString("account_name"), rs.getString("marketplace"), runMapper.mapRow(rs, n)), args.toArray());
    }

    /** The history of the client's runs, newest first. */
    public List<AccountRun> history(UUID clientId, int limit) {
        return jdbc.query("SELECT a.name AS account_name, a.marketplace, " + RUN_COLUMNS.replaceAll("(^|, )(\\w+)", "$1r.$2")
                + " FROM workspace_audit_run r JOIN workspace_account a ON a.id = r.account_id AND a.client_id = r.client_id "
                + "WHERE r.client_id = ? ORDER BY r.created_at DESC LIMIT ?", (rs, n) -> new AccountRun(rs.getObject("account_id", UUID.class),
                rs.getString("account_name"), rs.getString("marketplace"), runMapper.mapRow(rs, n)), clientId, limit);
    }

    /** The newest run of an account that ended, for the comparison with the context now. */
    public Optional<Run> lastFinished(UUID clientId, UUID accountId) {
        return jdbc.query("SELECT " + RUN_COLUMNS + " FROM workspace_audit_run WHERE client_id = ? AND account_id = ? AND status IN ('DONE', 'FAILED') "
                + "ORDER BY created_at DESC, finished_at DESC NULLS LAST, id DESC LIMIT 1", runMapper, clientId, accountId).stream().findFirst();
    }

    Optional<Run> lastWholeAccountRun(UUID clientId, UUID accountId) {
        return jdbc.query("SELECT " + RUN_COLUMNS + " FROM workspace_audit_run WHERE client_id = ? AND account_id = ? "
                        + "AND listing_ids IS NULL AND status IN ('DONE', 'FAILED') ORDER BY created_at DESC, finished_at DESC NULLS LAST, id DESC LIMIT 1",
                runMapper, clientId, accountId).stream().findFirst();
    }

    public record CatalogProgress(long checked, long outstanding, long queued, long running, long failed) {}

    /** Status for enabled accounts in the caller's permitted projects. This reads workspace rows only. */
    public CatalogProgress catalogProgress(UUID clientId, Collection<UUID> projectIds, String version) {
        return jdbc.queryForObject("""
                WITH scoped AS (
                    SELECT r.id, r.client_id FROM workspace_account r WHERE r.client_id = ? AND r.enabled
                      AND r.project_id = ANY (?::uuid[])
                ), listing_counts AS (
                    SELECT count(*) FILTER (WHERE v.catalog_version = ? AND v.trademark_ran AND v.trademark_reason = 'RAN'
                               AND v.content_hash = l.content_hash AND v.readings_hash IS NOT DISTINCT FROM l.readings_hash) AS checked,
                           count(*) AS total
                    FROM scoped s JOIN workspace_listing l ON l.client_id = s.client_id AND l.account_id = s.id
                    LEFT JOIN workspace_listing_audit v ON v.client_id = l.client_id AND v.listing_id = l.id
                    WHERE l.deleted_at IS NULL
                ), job_counts AS (
                    SELECT count(*) FILTER (WHERE j.status = 'QUEUED') AS queued,
                           count(*) FILTER (WHERE j.status = 'RUNNING') AS running,
                           count(*) FILTER (WHERE j.status = 'FAILED' OR (j.status = 'DONE' AND j.failed > 0)) AS failed
                    FROM scoped s CROSS JOIN LATERAL (
                        SELECT status, failed FROM workspace_audit_run
                        WHERE client_id = s.client_id AND account_id = s.id ORDER BY created_at DESC, id DESC LIMIT 1
                    ) j
                )
                SELECT checked, total - checked AS outstanding, queued, running, failed FROM listing_counts CROSS JOIN job_counts
                """, (rs, n) -> new CatalogProgress(rs.getLong("checked"), rs.getLong("outstanding"), rs.getLong("queued"),
                rs.getLong("running"), rs.getLong("failed")), clientId, projectIds.toArray(UUID[]::new), version);
    }

    public boolean hasOpenRun(UUID clientId, UUID accountId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM workspace_audit_run WHERE client_id = ? AND account_id = ? "
                + "AND status IN ('QUEUED', 'RUNNING'))", Boolean.class, clientId, accountId));
    }

    /** One enabled seller account that has a live listing, for the drift check and the periodic audit. */
    public record AccountRef(UUID clientId, UUID accountId, String marketplace, UUID projectId) {

        public AccountRef(UUID clientId, UUID accountId, String marketplace) {
            this(clientId, accountId, marketplace, null);
        }
    }

    public List<AccountRef> accountsWithListings() {
        return jdbc.query("SELECT a.client_id, a.id, a.marketplace, a.project_id FROM workspace_account a WHERE a.enabled AND EXISTS "
                + "(SELECT 1 FROM workspace_listing l WHERE l.account_id = a.id AND l.client_id = a.client_id AND l.deleted_at IS NULL) "
                + "ORDER BY a.client_id, a.id", (rs, n) -> new AccountRef(rs.getObject("client_id", UUID.class), rs.getObject("id", UUID.class),
                rs.getString("marketplace"), rs.getObject("project_id", UUID.class)));
    }

    /** The ids of the live listings of an account, in a stable order; when {@code only} is given, those of them that are in it. */
    public List<UUID> liveListingIds(UUID clientId, UUID accountId, Collection<UUID> only) {
        List<UUID> ids = jdbc.queryForList("SELECT id FROM workspace_listing WHERE client_id = ? AND account_id = ? AND deleted_at IS NULL "
                + "ORDER BY id", UUID.class, clientId, accountId);
        if (only == null) {
            return ids;
        }
        Set<UUID> wanted = new LinkedHashSet<>(only);
        return ids.stream().filter(wanted::contains).toList();
    }

    /** What a run found, from the results it stored (so a run that was taken again after a crash still counts what the first attempt found). */
    public Progress foundBy(UUID clientId, UUID runId, Progress progress) {
        long[] totals = jdbc.queryForObject("SELECT COUNT(*) FILTER (WHERE state = 'NEW_RISK' AND alerted_at IS NULL), "
                + "COALESCE(SUM(new_count) FILTER (WHERE state = 'NEW_RISK' AND alerted_at IS NULL), 0) FROM workspace_listing_audit "
                + "WHERE client_id = ? AND run_id = ?", (rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}, clientId, runId);
        return new Progress(progress.total(), progress.done(), progress.skipped(), progress.failed(), (int) totals[1], (int) totals[0]);
    }

    // ------------------------------------------------------------------ the latest result of a listing

    /** A picture kept with a listing, with what was read from it; {@code status} is null while nobody has read it. */
    public record Picture(UUID id, String status, String text) {
    }

    /** The pictures of a listing and the hash of their readings, taken together so that an audit is marked with what it read (ADR-104). */
    public record Pictures(String readingsHash, List<Picture> items) {
    }

    public Pictures pictures(UUID clientId, UUID listingId) {
        List<Picture> items = new ArrayList<>();
        String[] hash = new String[1];
        jdbc.query("SELECT l.readings_hash, a.id, a.ocr_status, a.ocr_text FROM workspace_listing l LEFT JOIN workspace_listing_asset a "
                + "ON a.listing_id = l.id AND a.client_id = l.client_id AND a.deleted_at IS NULL WHERE l.id = ? AND l.client_id = ? ORDER BY a.position, a.id",
                (RowCallbackHandler) rs -> {
                    hash[0] = rs.getString("readings_hash");
                    UUID id = rs.getObject("id", UUID.class);
                    if (id != null) {
                        items.add(new Picture(id, rs.getString("ocr_status"), rs.getString("ocr_text")));
                    }
                }, listingId, clientId);
        return new Pictures(hash[0], items);
    }

    /** The listings of one account whose stored audit read other pictures than the listing has now. */
    public List<UUID> staleReadings(UUID clientId, UUID accountId) {
        return jdbc.queryForList("SELECT l.id FROM workspace_listing l JOIN workspace_listing_audit a ON a.listing_id = l.id AND a.client_id = l.client_id "
                + "WHERE l.client_id = ? AND l.account_id = ? AND l.deleted_at IS NULL AND a.readings_hash IS DISTINCT FROM l.readings_hash",
                UUID.class, clientId, accountId);
    }

    public Optional<StoredAudit> audit(UUID clientId, UUID listingId) {
        return jdbc.query("SELECT a.*, " + PICTURES_CHANGED + " FROM workspace_listing_audit a WHERE a.listing_id = ? AND a.client_id = ?", auditMapper, listingId, clientId)
                .stream().findFirst();
    }

    /** The latest audit of a listing and its findings, in the order of the audit. */
    public record AuditAndFindings(StoredAudit audit, List<StoredFinding> findings) {
    }

    /**
     * The audit of a listing and its findings in one statement (ADR-068 §8: the page of a listing is held to a number of statements); empty when the listing
     * has no audit. The findings are those {@link #findings} gives.
     */
    public Optional<AuditAndFindings> auditAndFindings(UUID clientId, UUID listingId) {
        StoredAudit[] audit = new StoredAudit[1];
        List<StoredFinding> findings = new ArrayList<>();
        jdbc.query("SELECT a.*, " + PICTURES_CHANGED + ", f.id AS f_id, f.position AS f_position, f.pack AS f_pack, f.rule_id AS f_rule_id, f.level AS f_level, f.source AS f_source, "
                + "f.field AS f_field, f.span_start AS f_span_start, f.span_end AS f_span_end, f.mark AS f_mark, f.serial AS f_serial, "
                + "f.catalog_version AS f_catalog_version, f.watchlist_entry AS f_watchlist_entry, f.tsdr_url AS f_tsdr_url, f.message AS f_message, "
                + "f.suggestion AS f_suggestion, f.is_new AS f_is_new, f.asset_id AS f_asset_id, f.about AS f_about FROM workspace_listing_audit a LEFT JOIN workspace_listing_finding f "
                + "ON f.listing_id = a.listing_id AND f.client_id = a.client_id WHERE a.listing_id = ? AND a.client_id = ? ORDER BY f.position",
                (RowCallbackHandler) rs -> {
                    if (audit[0] == null) {
                        audit[0] = auditMapper.mapRow(rs, 0);
                    }
                    if (rs.getObject("f_id") != null) {
                        findings.add(new StoredFinding(rs.getLong("f_id"), rs.getInt("f_position"), rs.getString("f_pack"), rs.getString("f_rule_id"),
                                Level.of(rs.getString("f_level")).orElseThrow(), Source.valueOf(rs.getString("f_source")), rs.getString("f_field"),
                                (Integer) rs.getObject("f_span_start"), (Integer) rs.getObject("f_span_end"), rs.getString("f_mark"), rs.getString("f_serial"),
                                rs.getString("f_catalog_version"), rs.getObject("f_watchlist_entry", UUID.class), rs.getString("f_tsdr_url"),
                                rs.getString("f_message"), rs.getString("f_suggestion"), rs.getBoolean("f_is_new"),
                                rs.getObject("f_asset_id", UUID.class), rs.getString("f_about")));
                    }
                }, listingId, clientId);
        return audit[0] == null ? Optional.empty() : Optional.of(new AuditAndFindings(audit[0], List.copyOf(findings)));
    }

    public Map<UUID, StoredAudit> audits(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, StoredAudit> found = new HashMap<>();
        List<UUID> all = new ArrayList<>(listingIds);
        for (int from = 0; from < all.size(); from += 1000) {
            List<UUID> chunk = all.subList(from, Math.min(all.size(), from + 1000));
            jdbc.query("SELECT a.*, " + PICTURES_CHANGED + " FROM workspace_listing_audit a WHERE a.client_id = ? AND a.listing_id = ANY (?)", (PreparedStatementSetter) ps -> {
                ps.setObject(1, clientId);
                ps.setArray(2, ps.getConnection().createArrayOf("uuid", chunk.toArray()));
            }, (RowCallbackHandler) rs -> {
                StoredAudit audit = auditMapper.mapRow(rs, 0);
                found.put(audit.listingId(), audit);
            });
        }
        return found;
    }

    /** What the list shows of each of these listings; a listing with no audit has no entry. */
    public Map<UUID, AuditView> views(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, AuditView> views = new LinkedHashMap<>();
        audits(clientId, listingIds).forEach((id, a) -> views.put(id, new AuditView(id, a.state(), a.errorCount(), a.warningCount(), a.newCount(),
                a.auditedAt(), a.trademarkRan(), a.catalogVersion())));
        return views;
    }

    public List<StoredFinding> findings(UUID clientId, UUID listingId) {
        return jdbc.query("SELECT * FROM workspace_listing_finding WHERE client_id = ? AND listing_id = ? ORDER BY position", (rs, n) ->
                new StoredFinding(rs.getLong("id"), rs.getInt("position"), rs.getString("pack"), rs.getString("rule_id"),
                        Level.of(rs.getString("level")).orElseThrow(), Source.valueOf(rs.getString("source")), rs.getString("field"),
                        (Integer) rs.getObject("span_start"), (Integer) rs.getObject("span_end"), rs.getString("mark"), rs.getString("serial"),
                        rs.getString("catalog_version"), rs.getObject("watchlist_entry", UUID.class), rs.getString("tsdr_url"),
                        rs.getString("message"), rs.getString("suggestion"), rs.getBoolean("is_new"), rs.getObject("asset_id", UUID.class),
                        rs.getString("about")), clientId, listingId);
    }

    /** The audits and the findings of many listings, read together. */
    public record AuditsAndFindings(Map<UUID, StoredAudit> audits, Map<UUID, List<StoredFinding>> findings) {
    }

    /**
     * The latest audits and the findings of these listings in **one** statement (ADR-069: the page of a family is held to a number of statements): what
     * {@link #audits} and {@link #findingsOf} give, from one join. A listing without an audit is absent from both maps.
     */
    public AuditsAndFindings auditsAndFindings(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, StoredAudit> audits = new HashMap<>();
        Map<UUID, List<StoredFinding>> findings = new HashMap<>();
        List<UUID> all = new ArrayList<>(listingIds);
        for (int from = 0; from < all.size(); from += 1000) {
            UUID[] chunk = all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new);
            jdbc.query("SELECT a.*, " + PICTURES_CHANGED + ", f.id AS f_id, f.position AS f_position, f.pack AS f_pack, f.rule_id AS f_rule_id, f.level AS f_level, f.source AS f_source, "
                    + "f.field AS f_field, f.span_start AS f_span_start, f.span_end AS f_span_end, f.mark AS f_mark, f.serial AS f_serial, "
                    + "f.catalog_version AS f_catalog_version, f.watchlist_entry AS f_watchlist_entry, f.tsdr_url AS f_tsdr_url, f.message AS f_message, "
                    + "f.suggestion AS f_suggestion, f.is_new AS f_is_new, f.asset_id AS f_asset_id, f.about AS f_about FROM workspace_listing_audit a LEFT JOIN workspace_listing_finding f "
                    + "ON f.listing_id = a.listing_id AND f.client_id = a.client_id WHERE a.client_id = ? AND a.listing_id = ANY (?) ORDER BY a.listing_id, f.position",
                    (RowCallbackHandler) rs -> {
                        UUID id = rs.getObject("listing_id", UUID.class);
                        if (!audits.containsKey(id)) {
                            audits.put(id, auditMapper.mapRow(rs, 0));
                        }
                        if (rs.getObject("f_id") != null) {
                            findings.computeIfAbsent(id, k -> new ArrayList<>()).add(new StoredFinding(rs.getLong("f_id"), rs.getInt("f_position"), rs.getString("f_pack"),
                                    rs.getString("f_rule_id"), Level.of(rs.getString("f_level")).orElseThrow(), Source.valueOf(rs.getString("f_source")), rs.getString("f_field"),
                                    (Integer) rs.getObject("f_span_start"), (Integer) rs.getObject("f_span_end"), rs.getString("f_mark"), rs.getString("f_serial"),
                                    rs.getString("f_catalog_version"), rs.getObject("f_watchlist_entry", UUID.class), rs.getString("f_tsdr_url"), rs.getString("f_message"),
                                    rs.getString("f_suggestion"), rs.getBoolean("f_is_new"), rs.getObject("f_asset_id", UUID.class), rs.getString("f_about")));
                        }
                    }, clientId, chunk);
        }
        return new AuditsAndFindings(audits, findings);
    }

    /** The findings of these listings in the order of each audit, by listing, in one statement (the page of a family, ADR-069); a listing without findings is absent. */
    public Map<UUID, List<StoredFinding>> findingsOf(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, List<StoredFinding>> found = new HashMap<>();
        List<UUID> all = new ArrayList<>(listingIds);
        for (int from = 0; from < all.size(); from += 1000) {
            UUID[] chunk = all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new);
            jdbc.query("SELECT * FROM workspace_listing_finding WHERE client_id = ? AND listing_id = ANY (?) ORDER BY listing_id, position", (RowCallbackHandler) rs ->
                    found.computeIfAbsent(rs.getObject("listing_id", UUID.class), id -> new ArrayList<>()).add(new StoredFinding(rs.getLong("id"),
                            rs.getInt("position"), rs.getString("pack"), rs.getString("rule_id"), Level.of(rs.getString("level")).orElseThrow(),
                            Source.valueOf(rs.getString("source")), rs.getString("field"), (Integer) rs.getObject("span_start"),
                            (Integer) rs.getObject("span_end"), rs.getString("mark"), rs.getString("serial"), rs.getString("catalog_version"),
                            rs.getObject("watchlist_entry", UUID.class), rs.getString("tsdr_url"), rs.getString("message"), rs.getString("suggestion"),
                            rs.getBoolean("is_new"), rs.getObject("asset_id", UUID.class), rs.getString("about"))), clientId, chunk);
        }
        return found;
    }

    /** Fills the fingerprint of the verdicts of a listing that have none, before the check they were given on is replaced (ADR-127). */
    void fingerprintVerdicts(UUID clientId, UUID listingId) {
        verdicts.ofListing(clientId, listingId);
    }

    /** The same for the next verdicts of all listings, at most {@code limit} after the row {@code after}; answers where to go on, 0 when there is none left. */
    public long fingerprintVerdicts(long after, int limit) {
        return verdicts.next(after, limit);
    }

    /** A started attempt supersedes old strict evidence, including if a dependency fails before saving. */
    public void invalidateVerification(UUID clientId, UUID listingId) {
        jdbc.update("UPDATE workspace_listing_audit SET trademark_verification_key = NULL "
                + "WHERE client_id = ? AND listing_id = ? AND trademark_verification_key IS NOT NULL", clientId, listingId);
    }

    boolean hasVerification(UUID clientId, UUID listingId, UUID runId, String key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM workspace_listing_audit
                    WHERE client_id = ? AND listing_id = ? AND run_id = ? AND trademark_verification_key = ?)
                """, Boolean.class, clientId, listingId, runId, key));
    }

    /**
     * What an open alert (ADR-077) or an open risk of the dashboards (ADR-074) says about a listing's catalog marks: {@code A:} and the mark as an alert matches it,
     * or the key of the risk. The information finding of such a mark is kept (ADR-130), so that both can say why it asks for nothing any more.
     */
    Set<String> marksSpokenOf(UUID clientId, UUID listingId) {
        return new HashSet<>(jdbc.queryForList("SELECT 'A:' || subject FROM workspace_alert WHERE client_id = ? AND listing_id = ? AND subject_kind = 'CATALOG' "
                + "AND status IN ('NEW', 'IN_PROGRESS') UNION SELECT mark_key FROM workspace_dashboard_risk WHERE client_id = ? AND listing_id = ? AND resolved_at IS NULL",
                String.class, clientId, listingId, clientId, listingId));
    }

    /**
     * Stores the latest audit of a listing and replaces its findings, in one transaction, only if the listing is still at {@code listingVersion}
     * and not deleted. Returns false when the listing changed meanwhile (the caller reads it again); nothing was written then.
     */
    public boolean save(StoredAudit audit, List<NewFinding> findings) {
        return save(audit, findings, null);
    }

    public boolean save(StoredAudit audit, List<NewFinding> findings, String verificationKey) {
        return save(audit, findings, verificationKey, null);
    }

    public boolean save(StoredAudit audit, List<NewFinding> findings, String verificationKey, UUID appCheckId) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            // ADR-073 §3: while the work queue is on, a finding keeps the time it first appeared on its listing; read before the audit row is replaced
            Map<String, Instant> firstSeen = keepFirstSeen ? firstSeen(audit.clientId(), audit.listingId()) : null;
            int written =jdbc.update("INSERT INTO workspace_listing_audit (listing_id, client_id, account_id, run_id, state, input_hash, analysis_version, "
                    + "rules_analysis, trademark_analysis, trademark_ran, listing_version, catalog_version, watchlist_version, error_count, warning_count, "
                    + "new_count, audited_at, alerted_at, ack_at, trademark_reason, rule_profile_version, template_requirements_version, readings_hash, content_hash, trademark_verification_key, app_check_id) SELECT l.id, l.client_id, l.account_id, ?, ?, ?, ?, ?, ?, ?, l.version, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, l.content_hash, ?, ? "
                    + "FROM workspace_listing l WHERE l.id = ? AND l.client_id = ? AND l.version = ? AND l.deleted_at IS NULL "
                    + "ON CONFLICT (listing_id) DO UPDATE SET run_id = EXCLUDED.run_id, state = EXCLUDED.state, input_hash = EXCLUDED.input_hash, "
                    + "analysis_version = EXCLUDED.analysis_version, rules_analysis = EXCLUDED.rules_analysis, trademark_analysis = EXCLUDED.trademark_analysis, "
                    + "trademark_ran = EXCLUDED.trademark_ran, listing_version = EXCLUDED.listing_version, catalog_version = EXCLUDED.catalog_version, "
                    + "watchlist_version = EXCLUDED.watchlist_version, error_count = EXCLUDED.error_count, warning_count = EXCLUDED.warning_count, "
                    + "new_count = EXCLUDED.new_count, audited_at = EXCLUDED.audited_at, alerted_at = EXCLUDED.alerted_at, ack_at = EXCLUDED.ack_at, "
                    + "trademark_reason = EXCLUDED.trademark_reason, rule_profile_version = EXCLUDED.rule_profile_version, "
                    + "template_requirements_version = EXCLUDED.template_requirements_version, readings_hash = EXCLUDED.readings_hash, content_hash = EXCLUDED.content_hash, "
                    + "trademark_verification_key = EXCLUDED.trademark_verification_key, app_check_id = EXCLUDED.app_check_id",
                    audit.runId(), audit.state().name(), audit.inputHash(), audit.analysisVersion(), audit.rulesAnalysis(), audit.trademarkAnalysis(),
                    audit.trademarkRan(), audit.catalogVersion(), audit.watchlistVersion(), audit.errorCount(), audit.warningCount(), audit.newCount(),
                    ts(audit.auditedAt()), ts(audit.alertedAt()), ts(audit.ackAt()),
                    audit.trademarkReason() == null ? null : audit.trademarkReason().name(), audit.ruleProfileVersion(), audit.templateRequirementsVersion(),
                    audit.readingsHash(), verificationKey, appCheckId,
                    audit.listingId(), audit.clientId(), audit.listingVersion());
            if (written == 0) {
                status.setRollbackOnly();
                return false;
            }
            jdbc.update("DELETE FROM workspace_listing_finding WHERE listing_id = ? AND client_id = ?", audit.listingId(), audit.clientId());
            int[] position = {0};
            jdbc.batchUpdate("INSERT INTO workspace_listing_finding (client_id, listing_id, position, pack, rule_id, level, source, field, span_start, "
                    + "span_end, mark, serial, catalog_version, watchlist_entry, tsdr_url, message, suggestion, is_new, asset_id, about) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", findings, 200, (ps, f) -> {
                ps.setObject(1, audit.clientId());
                ps.setObject(2, audit.listingId());
                ps.setInt(3, position[0]++);
                ps.setString(4, f.pack());
                ps.setString(5, f.ruleId());
                ps.setString(6, f.level().code());
                ps.setString(7, f.source().name());
                ps.setString(8, cut(f.field(), 64));
                ps.setObject(9, f.spanStart());
                ps.setObject(10, f.spanEnd());
                ps.setString(11, cut(f.mark(), 255));
                ps.setString(12, cut(f.serial(), 64));
                ps.setString(13, cut(f.catalogVersion(), 255));
                ps.setObject(14, f.watchlistEntry());
                ps.setString(15, cut(f.tsdrUrl(), 512));
                ps.setString(16, f.message());
                ps.setString(17, f.suggestion());
                ps.setBoolean(18, f.isNew());
                ps.setObject(19, f.assetId());
                ps.setString(20, cut(f.about(), 255));
            });
            if (firstSeen != null) {
                int[] at = {0};
                jdbc.batchUpdate("UPDATE workspace_listing_finding SET first_seen_at = ? WHERE listing_id = ? AND client_id = ? AND position = ?", findings, 200,
                        (ps, f) -> {
                            ps.setTimestamp(1, ts(firstSeen.getOrDefault(f.identity(), audit.auditedAt())));
                            ps.setObject(2, audit.listingId());
                            ps.setObject(3, audit.clientId());
                            ps.setInt(4, at[0]++);
                        });
            }
            if (events != null) {
                events.publishEvent(new com.thanhdatpb.listingguard.api.workspace.WorkspaceEvents.DataTouched(audit.clientId(), audit.accountId(), audit.listingId()));
            }
            return true;
        }));
    }

    /** Whoever counts results (ADR-074) hears that one was stored, after the commit; with nothing listening this does nothing. */
    private org.springframework.context.ApplicationEventPublisher events;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEvents(org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
    }

    /** Whether findings keep the time they first appeared: only while the work queue (ADR-073) is on, so with it off a row is exactly what it was. */
    private boolean keepFirstSeen;

    @org.springframework.beans.factory.annotation.Value("${listing-guard.workspace.queue.enabled:false}")
    void setKeepFirstSeen(boolean keep) {
        this.keepFirstSeen = keep;
    }

    /** When each finding of the listing's stored result first appeared, by what makes it the same finding ({@link StoredFinding#identity}). */
    private Map<String, Instant> firstSeen(UUID clientId, UUID listingId) {
        Map<String, Instant> found = new HashMap<>();
        jdbc.query("SELECT f.source, f.rule_id, f.field, f.watchlist_entry, f.mark, COALESCE(f.first_seen_at, a.audited_at) AS since FROM workspace_listing_finding f "
                + "JOIN workspace_listing_audit a ON a.listing_id = f.listing_id AND a.client_id = f.client_id WHERE f.listing_id = ? AND f.client_id = ?",
                (RowCallbackHandler) rs -> {
                    StoredFinding stored = new StoredFinding(0, 0, "", rs.getString("rule_id"), Level.INFO, Source.valueOf(rs.getString("source")), rs.getString("field"),
                            null, null, rs.getString("mark"), null, null, rs.getObject("watchlist_entry", UUID.class), null, "", null, false);
                    found.merge(stored.identity(), instant(rs.getObject("since", OffsetDateTime.class)), (a, b) -> a.isBefore(b) ? a : b);
                }, listingId, clientId);
        return found;
    }

    private static String cut(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, Math.min(max, text.codePointCount(0, text.length()))));
    }

    /** How long the check of the listing took in this run (ADR-132); "Chất lượng kiểm" reads it. */
    public void timed(UUID clientId, UUID listingId, UUID runId, long millis) {
        jdbc.update("UPDATE workspace_listing_audit SET check_millis = ? WHERE listing_id = ? AND client_id = ? AND run_id = ?",
                (int) Math.min(millis, Integer.MAX_VALUE), listingId, clientId, runId);
    }

    /** The person has seen the new risks of this listing: they stop being new, and the listing goes back to its error or warning state. */
    public boolean acknowledge(UUID clientId, UUID listingId) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            int changed = jdbc.update("UPDATE workspace_listing_audit SET ack_at = ?, new_count = 0, state = CASE WHEN error_count > 0 THEN 'ERROR' "
                    + "WHEN warning_count > 0 THEN 'WARNING' ELSE 'CLEAN' END WHERE listing_id = ? AND client_id = ? AND state = 'NEW_RISK'",
                    ts(clock.instant()), listingId, clientId);
            if (changed == 1) {
                jdbc.update("UPDATE workspace_listing_finding SET is_new = FALSE WHERE listing_id = ? AND client_id = ?", listingId, clientId);
            }
            return changed == 1;
        }));
    }

    // ------------------------------------------------------------------ counts for the pages

    public StateCounts counts(UUID clientId, UUID ownerId) {
        return counts(clientId, ownerId, null);
    }

    /** {@code projectIds} limits the count to the listings of the accounts of those projects (ADR-066); null counts the whole client. */
    public StateCounts counts(UUID clientId, UUID ownerId, java.util.Collection<UUID> projectIds) {
        List<Object> list = new ArrayList<>();
        list.add(clientId);
        String owner = "";
        if (ownerId != null) {
            owner = " AND l.owner_account_id = ?";
            list.add(ownerId);
        }
        owner += inProjects("l", projectIds, list);
        Object[] args = list.toArray();
        long[] n = new long[6];
        jdbc.query("SELECT a.state, COUNT(*) AS n FROM workspace_listing l LEFT JOIN workspace_listing_audit a ON a.listing_id = l.id "
                + "AND a.client_id = l.client_id WHERE l.client_id = ? AND l.deleted_at IS NULL" + owner + " GROUP BY a.state", rs -> {
            String state = rs.getString("state");
            int index = state == null ? 5 : switch (State.valueOf(state)) {
                case CLEAN -> 0;
                case WARNING -> 1;
                case ERROR -> 2;
                case NEW_RISK -> 3;
                case INCOMPLETE -> 4;
            };
            n[index] += rs.getLong("n");
        }, args);
        return new StateCounts(n[0], n[1], n[2], n[3], n[4], n[5]);
    }

    /**
     * How many live listings of the client have a new risk nobody has seen (optionally only those of one person): the same figure as {@code counts(...).newRisk()}, from the
     * index of the new risks (V62) instead of a count of every listing of the client. The menu of the workspace mode asks for it on every page (ADR-065).
     */
    public long newRiskCount(UUID clientId, UUID ownerId) {
        return newRiskCount(clientId, ownerId, null);
    }

    /** The same, only for the accounts of these projects (ADR-066); null reads the whole client. */
    public long newRiskCount(UUID clientId, UUID ownerId, java.util.Collection<UUID> projectIds) {
        List<Object> list = new ArrayList<>();
        list.add(clientId);
        String owner = "";
        if (ownerId != null) {
            owner = " AND l.owner_account_id = ?";
            list.add(ownerId);
        }
        owner += inProjects("l", projectIds, list);
        Object[] args = list.toArray();
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_audit a JOIN workspace_listing l ON l.id = a.listing_id AND l.client_id = a.client_id "
                + "WHERE a.client_id = ? AND a.state = 'NEW_RISK' AND l.deleted_at IS NULL" + owner, Long.class, args);
    }

    /** The most recent time a listing of the client was audited, or null. */
    public Instant lastAuditedAt(UUID clientId, java.util.Collection<UUID> projectIds) {
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        String scope = inProjects("au", projectIds, args);
        return instant(jdbc.queryForObject("SELECT max(au.audited_at) FROM workspace_listing_audit au WHERE au.client_id = ?" + scope,
                OffsetDateTime.class, args.toArray()));
    }

    public Instant lastAuditedAt(UUID clientId) {
        return instant(jdbc.queryForObject("SELECT max(audited_at) FROM workspace_listing_audit WHERE client_id = ?", OffsetDateTime.class, clientId));
    }

    // ------------------------------------------------------------------ alerts

    /** The new risks nobody was told about yet, one row per finding. Every row is of this client. */
    public List<AlertRow> unalerted(UUID clientId) {
        return jdbc.query("SELECT l.id AS listing_id, l.sku, a.id AS account_id, a.name AS account_name, a.project_id, l.owner_account_id, f.field, f.mark, "
                + "f.level, f.span_start, f.span_end FROM workspace_listing_audit au "
                + "JOIN workspace_listing l ON l.id = au.listing_id AND l.client_id = au.client_id AND l.deleted_at IS NULL "
                + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "JOIN workspace_listing_finding f ON f.listing_id = au.listing_id AND f.client_id = au.client_id AND f.is_new "
                + "WHERE au.client_id = ? AND au.state = 'NEW_RISK' AND au.alerted_at IS NULL ORDER BY a.name, l.sku, f.position",
                (rs, n) -> new AlertRow(rs.getObject("listing_id", UUID.class), rs.getString("sku"), rs.getObject("account_id", UUID.class),
                        rs.getString("account_name"), rs.getObject("owner_account_id", UUID.class), rs.getString("field"), rs.getString("mark"),
                        Level.of(rs.getString("level")).orElseThrow(), (Integer) rs.getObject("span_start"), (Integer) rs.getObject("span_end"),
                        rs.getObject("project_id", UUID.class)),
                clientId);
    }

    /** The stored fields of these listings of the client, for the excerpts of an alert. */
    public Map<UUID, String> fieldsOf(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, String> fields = new HashMap<>();
        List<UUID> all = new ArrayList<>(listingIds);
        for (int from = 0; from < all.size(); from += 500) {
            List<UUID> chunk = all.subList(from, Math.min(all.size(), from + 500));
            jdbc.query("SELECT id, fields::text AS fields FROM workspace_listing WHERE client_id = ? AND id = ANY (?)",
                    (PreparedStatementSetter) ps -> {
                        ps.setObject(1, clientId);
                        ps.setArray(2, ps.getConnection().createArrayOf("uuid", chunk.toArray()));
                    }, (RowCallbackHandler) rs -> {
                        fields.put(rs.getObject("id", UUID.class), rs.getString("fields"));
                    });
        }
        return fields;
    }

    public void markAlerted(UUID clientId, Collection<UUID> listingIds, Instant at) {
        List<UUID> all = new ArrayList<>(listingIds);
        for (int from = 0; from < all.size(); from += 1000) {
            List<UUID> chunk = all.subList(from, Math.min(all.size(), from + 1000));
            jdbc.update(con -> {
                var ps = con.prepareStatement("UPDATE workspace_listing_audit SET alerted_at = ? WHERE client_id = ? AND listing_id = ANY (?) "
                        + "AND alerted_at IS NULL");
                ps.setTimestamp(1, ts(at));
                ps.setObject(2, clientId);
                ps.setArray(3, con.createArrayOf("uuid", chunk.toArray()));
                return ps;
            });
        }
    }

    public boolean emailEnabled(UUID clientId, UUID accountId) {
        return jdbc.query("SELECT email_enabled FROM workspace_alert_pref WHERE account_id = ? AND client_id = ?", (rs, n) -> rs.getBoolean(1),
                accountId, clientId).stream().findFirst().orElse(true);
    }

    public Set<UUID> emailDisabled(UUID clientId) {
        return new LinkedHashSet<>(jdbc.queryForList("SELECT account_id FROM workspace_alert_pref WHERE client_id = ? AND NOT email_enabled",
                UUID.class, clientId));
    }

    public void setEmailEnabled(UUID clientId, UUID accountId, boolean enabled) {
        jdbc.update("INSERT INTO workspace_alert_pref (account_id, client_id, email_enabled, updated_at) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT (account_id) DO UPDATE SET email_enabled = EXCLUDED.email_enabled, updated_at = EXCLUDED.updated_at "
                + "WHERE workspace_alert_pref.client_id = EXCLUDED.client_id", accountId, clientId, enabled, ts(clock.instant()));
    }

    /** How many e-mails each person got on this day, in one statement; a person with none is absent. */
    public Map<UUID, Integer> sentCounts(UUID clientId, LocalDate day) {
        Map<UUID, Integer> sent = new HashMap<>();
        jdbc.query("SELECT recipient_id, COUNT(*) FROM workspace_alert_log WHERE client_id = ? AND sent_on = ? GROUP BY recipient_id",
                (RowCallbackHandler) rs -> sent.put(rs.getObject(1, UUID.class), rs.getInt(2)), clientId, java.sql.Date.valueOf(day));
        return sent;
    }

    public void logSent(UUID clientId, UUID recipientId, UUID runId, LocalDate day, int listings) {
        jdbc.update("INSERT INTO workspace_alert_log (client_id, recipient_id, run_id, sent_on, listing_count) VALUES (?, ?, ?, ?, ?)", clientId,
                recipientId, runId, java.sql.Date.valueOf(day), listings);
    }
}
