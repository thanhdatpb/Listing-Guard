package com.thanhdatpb.listingguard.api.workspace.dashboard;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Makes the tables of the dashboards (V71) from the data they count (ADR-074 §2). One method counts one seller account again, from the rows themselves: the
 * count after a change and the periodic count are the same statements, so they cannot disagree and running either twice changes nothing. Only ids, codes, counts,
 * marks and times are read, never a cell of a listing. Every statement starts from {@code client_id = ?}.
 */
@Repository
@DashboardsEnabled
public class DashboardRollupStore {

    /** The person of a count that belongs to nobody. */
    public static final UUID NOBODY = new UUID(0, 0);

    /** What is counted as things stand, and what is counted on the day it happened. */
    static final String GAUGES = "'sets','sets_changed','new_children','sets_new_risk','sets_blocked','blocked_rule','blocked_mark'";
    static final String FLOWS = "'sent','approved','sent_back','export_files','export_sets','export_rows','gate_opened','verdicts','false_positive','bulk_rows'";

    /** What makes two findings the same mark of a listing: the watchlist entry, else the mark, else the rule. */
    private static final String MARK_KEY = "left(CASE WHEN f.watchlist_entry IS NOT NULL THEN 'W:' || f.watchlist_entry::text WHEN f.mark IS NOT NULL "
            + "THEN 'C:' || lower(f.mark) ELSE 'X:' || f.rule_id END, 300)";

    private static final String INSERT = "INSERT INTO workspace_dashboard_count (client_id, project_id, account_id, day, metric, dim, owner_id, value) ";

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final DashboardProperties properties;
    private final TransactionTemplate transaction;
    private final boolean blockOnError;

    public DashboardRollupStore(JdbcTemplate jdbc, Clock clock, DashboardProperties properties, PlatformTransactionManager manager,
                                @Value("${listing-guard.workspace.block-on-error:true}") boolean blockOnError) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.properties = properties;
        this.transaction = new TransactionTemplate(manager);
        this.blockOnError = blockOnError;
    }

    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), properties.zone());
    }

    /** A seller account of a project: what a count is made of. */
    public record Account(UUID clientId, UUID accountId, UUID projectId) {
    }

    private static final String ACCOUNTS = "SELECT client_id, id, project_id FROM workspace_account WHERE project_id IS NOT NULL";

    private static Account account(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Account(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class));
    }

    /** Every seller account that is in a project, of every client. */
    public List<Account> accounts() {
        return jdbc.query(ACCOUNTS + " ORDER BY client_id, id", (rs, n) -> account(rs));
    }

    /** The seller accounts of one client that are in a project. */
    public List<Account> accounts(UUID clientId) {
        return jdbc.query(ACCOUNTS + " AND client_id = ? ORDER BY id", (rs, n) -> account(rs), clientId);
    }

    /** Every project of every client: the groups of one without an account are resolved too. */
    public List<Map.Entry<UUID, UUID>> projects() {
        return jdbc.query("SELECT client_id, id FROM workspace_project ORDER BY client_id, id",
                (rs, n) -> Map.entry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)));
    }

    public Optional<Account> account(UUID clientId, UUID accountId) {
        return jdbc.query(ACCOUNTS + " AND client_id = ? AND id = ?", (rs, n) -> account(rs), clientId, accountId).stream().findFirst();
    }

    public Optional<UUID> accountOfListing(UUID clientId, UUID listingId) {
        return jdbc.query("SELECT account_id FROM workspace_listing WHERE client_id = ? AND id = ?", (rs, n) -> rs.getObject(1, UUID.class), clientId, listingId)
                .stream().findFirst();
    }

    // ------------------------------------------------------------------ one account

    /** Counts an account again: how it stands today, and what happened on each day from {@code since}. */
    public void recompute(Account account, LocalDate since) {
        transaction.executeWithoutResult(status -> {
            // one count of an account at a time: the periodic one and the one after a change would otherwise write the same rows
            lock(account.accountId());
            UUID client = account.clientId();
            UUID id = account.accountId();
            LocalDate day = today();
            // an account that moved to another project takes nothing of the old one with it
            jdbc.update("DELETE FROM workspace_dashboard_count WHERE client_id = ? AND account_id = ? AND project_id <> ?", client, id, account.projectId());
            jdbc.update("DELETE FROM workspace_dashboard_risk WHERE client_id = ? AND account_id = ? AND project_id <> ?", client, id, account.projectId());
            jdbc.update("DELETE FROM workspace_dashboard_count WHERE client_id = ? AND account_id = ? AND day = ? AND metric IN (" + GAUGES + ")", client, id,
                    Date.valueOf(day));
            jdbc.update("DELETE FROM workspace_dashboard_count WHERE client_id = ? AND account_id = ? AND day >= ? AND metric IN (" + FLOWS + ")", client, id,
                    Date.valueOf(since));
            gauges(account, day);
            flows(account, since);
            risks(account);
            jdbc.update("INSERT INTO workspace_dashboard_state (account_id, client_id, project_id, snapshot_day, computed_at) VALUES (?, ?, ?, ?, ?) "
                    + "ON CONFLICT (account_id) DO UPDATE SET project_id = EXCLUDED.project_id, snapshot_day = EXCLUDED.snapshot_day, computed_at = EXCLUDED.computed_at",
                    id, client, account.projectId(), Date.valueOf(day), Timestamp.from(clock.instant()));
        });
    }

    private void lock(UUID id) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {
        }, "workspace-dashboard:" + id);
    }

    /**
     * The sets of one account with what each of them is: its status and its person are those of its parent row (an orphan family: its first child, ADR-069), and
     * a mark of a set is a mark of one of its rows. "Changed" and "new" are the rows of the screen of changes not exported yet (ADR-070).
     */
    private String sets() {
        return "WITH rows AS (SELECT l.sku, l.status, l.owner_account_id, l.exported_hash, CASE WHEN a.marketplace = 'AMAZON' THEN COALESCE(l.parent_sku, l.sku) "
                + "ELSE l.sku END AS fam, au.state = 'NEW_RISK' AS new_risk, " + WorkspaceListings.blockedCondition(blockOnError) + " AS blocked, "
                + "(l.discontinued_at IS NULL AND l.added_at IS NOT NULL AND l.exported_hash IS NULL) AS added, "
                + "((l.discontinued_at IS NULL AND l.exported_hash IS NOT NULL AND l.exported_hash <> l.content_hash) "
                + "OR (l.discontinued_at IS NOT NULL AND l.exported_hash IS NOT NULL AND (l.exported_at IS NULL OR l.exported_at < l.discontinued_at))) AS changed "
                + "FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "LEFT JOIN workspace_listing_audit au ON au.listing_id = l.id AND au.client_id = l.client_id "
                + "WHERE l.client_id = ? AND l.account_id = ? AND l.deleted_at IS NULL), "
                + "sets AS (SELECT fam, (array_agg(status ORDER BY (sku <> fam), sku))[1] AS status, "
                + "(array_agg(owner_account_id ORDER BY (sku <> fam), sku))[1] AS owner, "
                // the screen of changes asks the person of the parent row: an orphan family has none there
                + "(array_agg(owner_account_id) FILTER (WHERE sku = fam))[1] AS parent_owner, COALESCE(bool_or(new_risk), FALSE) AS new_risk, bool_or(blocked) AS blocked, "
                + "count(*) FILTER (WHERE added) AS added, count(*) FILTER (WHERE changed) AS changed, bool_or(exported_hash IS NOT NULL) AS posted "
                + "FROM rows GROUP BY fam) ";
    }

    private void gauges(Account account, LocalDate day) {
        UUID client = account.clientId();
        UUID id = account.accountId();
        jdbc.update(sets() + INSERT + "SELECT ?, ?, ?, ?, g.metric, g.dim, g.owner, sum(g.value) FROM (SELECT v.metric, v.dim, COALESCE(v.owner, ?) AS owner, v.value FROM sets s CROSS JOIN LATERAL (VALUES "
                + "('sets', s.status::text, s.owner, 1), "
                + "('sets_new_risk', '', s.owner, CASE WHEN s.new_risk THEN 1 ELSE 0 END), "
                + "('sets_blocked', '', s.owner, CASE WHEN s.blocked THEN 1 ELSE 0 END), "
                + "('sets_changed', '', s.parent_owner, CASE WHEN s.changed > 0 OR (s.added > 0 AND s.posted) THEN 1 ELSE 0 END), "
                + "('new_children', '', s.parent_owner, CASE WHEN s.posted THEN s.added ELSE 0 END)) AS v(metric, dim, owner, value) "
                + "WHERE v.value > 0) g GROUP BY g.metric, g.dim, g.owner",
                client, id, client, account.projectId(), id, Date.valueOf(day), NOBODY);
        // why the blocked sets are blocked: the rules whose error is on a blocked row, and the marks of a high risk there
        jdbc.update("WITH hit AS (SELECT CASE WHEN a.marketplace = 'AMAZON' THEN COALESCE(l.parent_sku, l.sku) ELSE l.sku END AS fam, "
                + "f.level, f.pack || ':' || CASE WHEN f.pack = 'clone-leftover' THEN 'ANY' ELSE a.marketplace END || ':' || f.rule_id AS rule, f.mark "
                + "FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "JOIN workspace_listing_audit au ON au.listing_id = l.id AND au.client_id = l.client_id "
                + "JOIN workspace_listing_finding f ON f.listing_id = l.id AND f.client_id = l.client_id "
                + "WHERE l.client_id = ? AND l.account_id = ? AND l.deleted_at IS NULL AND f.level IN ('error', 'high') AND "
                + WorkspaceListings.blockedCondition(blockOnError) + ") " + INSERT
                + "SELECT ?, ?, ?, ?, v.metric, v.dim, ?, count(DISTINCT h.fam) FROM hit h CROSS JOIN LATERAL (VALUES "
                + "('blocked_rule', CASE WHEN h.level = 'error' THEN h.rule END), ('blocked_mark', CASE WHEN h.level = 'high' THEN left(h.mark, 255) END)) "
                + "AS v(metric, dim) WHERE v.dim IS NOT NULL GROUP BY v.metric, v.dim", client, id, client, account.projectId(), id, Date.valueOf(day), NOBODY);
    }

    private void flows(Account account, LocalDate since) {
        UUID client = account.clientId();
        UUID id = account.accountId();
        Timestamp from = Timestamp.from(since.atStartOfDay(properties.zone()).toInstant());
        // each source gives (at, metric, dim, owner, value); they are added up by day
        counted(account, "SELECT r.submitted_at, 'sent', '', r.submitted_by, 1 FROM workspace_review r "
                + "WHERE r.client_id = ? AND r.account_id = ? AND r.submitted_at >= ?", client, id, from);
        counted(account, "SELECT r.decided_at, CASE r.outcome WHEN 'APPROVED' THEN 'approved' ELSE 'sent_back' END, '', r.submitted_by, 1 "
                + "FROM workspace_review r WHERE r.client_id = ? AND r.account_id = ? AND r.decided_at >= ? AND r.outcome IN ('APPROVED', 'CHANGES_REQUESTED')",
                client, id, from);
        counted(account, "SELECT e.exported_at, v.metric, COALESCE(e.export_scope, ''), e.exported_by, v.value FROM workspace_export_log e "
                + "CROSS JOIN LATERAL (VALUES ('export_files', 1), ('export_sets', e.set_count), ('export_rows', e.listing_count)) AS v(metric, value) "
                + "WHERE e.client_id = ? AND e.account_id = ? AND e.exported_at >= ? AND v.value > 0 AND COALESCE(e.export_scope, '') <> 'REMOVE'", client, id, from);
        counted(account, "SELECT o.opened_at, 'gate_opened', '', o.opened_by, 1 FROM workspace_status_override o JOIN workspace_listing l "
                + "ON l.id = o.listing_id AND l.client_id = o.client_id WHERE o.client_id = ? AND l.account_id = ? AND o.opened_at >= ?", client, id, from);
        counted(account, "SELECT w.updated_at, v.metric, w.pack_id || ':' || w.marketplace || ':' || w.rule_id, w.account_id, 1 "
                + "FROM workspace_finding_verdict w JOIN workspace_listing l ON l.id = w.listing_id AND l.client_id = w.client_id "
                + "CROSS JOIN LATERAL (VALUES ('verdicts', TRUE), ('false_positive', w.verdict = 'FALSE_POSITIVE')) AS v(metric, counts) "
                + "WHERE w.client_id = ? AND l.account_id = ? AND w.updated_at >= ? AND v.counts", client, id, from);
        // one row for each run: how many children (an Etsy listing is its own) it changed in this account; the number of runs is the number of dimensions
        counted(account, "SELECT b.created_at, 'bulk_rows', b.id::text, b.created_by, 1 FROM workspace_bulk_run_row x "
                + "JOIN workspace_bulk_run b ON b.id = x.run_id AND b.client_id = x.client_id "
                + "JOIN workspace_listing l ON l.id = x.listing_id AND l.client_id = x.client_id JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE x.client_id = ? AND l.account_id = ? AND b.created_at >= ? AND x.outcome = 'CHANGED' AND (a.marketplace <> 'AMAZON' OR l.parent_sku IS NOT NULL)",
                client, id, from);
    }

    private void counted(Account account, String source, Object... sourceArguments) {
        List<Object> args = new ArrayList<>(List.of(sourceArguments));
        args.add(account.clientId());
        args.add(account.projectId());
        args.add(account.accountId());
        args.add(properties.zone().getId());
        args.add(NOBODY);
        jdbc.update("WITH src (at, metric, dim, owner, value) AS (" + source + ") " + INSERT
                + "SELECT ?, ?, ?, d.day, d.metric, d.dim, d.owner, sum(d.value) FROM (SELECT (src.at AT TIME ZONE ?)::date AS day, src.metric, "
                + "left(src.dim, 255) AS dim, COALESCE(src.owner, ?) AS owner, src.value FROM src) d GROUP BY d.day, d.metric, d.dim, d.owner", args.toArray());
    }

    private void risks(Account account) {
        UUID client = account.clientId();
        UUID id = account.accountId();
        // a new risk the audit marked (a catalog or a watchlist changed): kept once, from the time the finding first appeared (ADR-073 keeps it from audit to audit)
        jdbc.update("INSERT INTO workspace_dashboard_risk (client_id, project_id, account_id, listing_id, mark_key, mark, trigger_kind, trigger_version, opened_at) "
                + "SELECT DISTINCT ON (f.listing_id, " + MARK_KEY + ") f.client_id, ?, l.account_id, f.listing_id, " + MARK_KEY + ", f.mark, "
                + "CASE WHEN f.source = 'WATCHLIST' THEN 'WATCHLIST' ELSE 'CATALOG' END, "
                + "COALESCE(CASE WHEN f.source = 'WATCHLIST' THEN au.watchlist_version ELSE f.catalog_version END, ''), COALESCE(f.first_seen_at, au.audited_at) "
                + "FROM workspace_listing_finding f JOIN workspace_listing_audit au ON au.listing_id = f.listing_id AND au.client_id = f.client_id "
                + "JOIN workspace_listing l ON l.id = f.listing_id AND l.client_id = f.client_id AND l.deleted_at IS NULL "
                + "WHERE f.client_id = ? AND l.account_id = ? AND f.is_new AND f.source IN ('CATALOG', 'WATCHLIST') "
                + "AND NOT EXISTS (SELECT 1 FROM workspace_dashboard_risk r WHERE r.listing_id = f.listing_id AND r.mark_key = " + MARK_KEY + " "
                + "AND r.resolved_at IS NULL) ORDER BY f.listing_id, " + MARK_KEY + ", f.position ON CONFLICT (listing_id, mark_key, opened_at) DO NOTHING",
                account.projectId(), client, id);
        // somebody opened the block of the listing with a reason after the news
        jdbc.update("UPDATE workspace_dashboard_risk r SET resolved_at = o.opened_at, resolution = 'OPENED' FROM workspace_status_override o WHERE r.client_id = ? "
                + "AND r.account_id = ? AND r.resolved_at IS NULL AND o.client_id = r.client_id AND o.listing_id = r.listing_id AND o.opened_at >= r.opened_at", client, id);
        jdbc.update("UPDATE workspace_dashboard_risk r SET resolved_at = l.deleted_at, resolution = 'REMOVED' FROM workspace_listing l WHERE r.client_id = ? "
                + "AND r.account_id = ? AND r.resolved_at IS NULL AND l.id = r.listing_id AND l.client_id = r.client_id AND l.deleted_at IS NOT NULL", client, id);
        // noise reduction (ADR-082): the mark is only informed about now. Nobody's work did that, so the risk leaves without counting as resolved
        jdbc.update("UPDATE workspace_dashboard_risk r SET resolved_at = au.audited_at, resolution = 'REMOVED' FROM workspace_listing_audit au WHERE r.client_id = ? "
                + "AND r.account_id = ? AND r.resolved_at IS NULL AND au.listing_id = r.listing_id AND au.client_id = r.client_id AND au.audited_at > r.opened_at "
                + "AND EXISTS (SELECT 1 FROM workspace_listing_finding f WHERE f.listing_id = r.listing_id AND f.client_id = r.client_id AND f.source <> 'RULE' "
                + "AND " + MARK_KEY + " = r.mark_key AND f.level = 'info') AND NOT EXISTS (SELECT 1 FROM workspace_listing_finding f WHERE f.listing_id = r.listing_id "
                + "AND f.client_id = r.client_id AND f.source <> 'RULE' AND " + MARK_KEY + " = r.mark_key AND f.level <> 'info')", client, id);
        // clean: a result made after the news, whose trademark part ran, no longer has the mark
        jdbc.update("UPDATE workspace_dashboard_risk r SET resolved_at = au.audited_at, resolution = 'CLEAN' FROM workspace_listing_audit au WHERE r.client_id = ? "
                + "AND r.account_id = ? AND r.resolved_at IS NULL AND au.listing_id = r.listing_id AND au.client_id = r.client_id AND au.audited_at > r.opened_at "
                + "AND au.trademark_reason IN ('RAN', 'WATCHLIST_ONLY') AND NOT EXISTS (SELECT 1 FROM workspace_listing_finding f WHERE f.listing_id = r.listing_id "
                + "AND f.client_id = r.client_id AND f.source <> 'RULE' AND " + MARK_KEY + " = r.mark_key)", client, id);
    }

    // ------------------------------------------------------------------ the groups of one project

    /** The groups the work queue has in a project now, as a lead sees them, kept as open rows; the ones it no longer has become resolved. */
    public void recomputeGroups(UUID clientId, UUID projectId, List<Unit> units) {
        Instant now = clock.instant();
        List<Group> groups = QueueModels.groups(units, now);
        transaction.executeWithoutResult(status -> {
            lock(projectId);
            Map<String, Long> open = new HashMap<>();
            jdbc.query("SELECT id, kind, cause FROM workspace_dashboard_group WHERE client_id = ? AND project_id = ? AND resolved_at IS NULL", rs -> {
                open.put(rs.getString("kind") + "|" + rs.getString("cause"), rs.getLong("id"));
            }, clientId, projectId);
            List<Object[]> added = new ArrayList<>();
            List<Object[]> kept = new ArrayList<>();
            for (Group group : groups) {
                Long id = open.remove(group.kind().name() + "|" + group.key());
                if (id == null) {
                    added.add(new Object[] {clientId, projectId, group.kind().name(), group.key(), group.tier().name(), Timestamp.from(now)});
                } else {
                    kept.add(new Object[] {group.tier().name(), id, group.tier().name()});
                }
            }
            jdbc.batchUpdate("INSERT INTO workspace_dashboard_group (client_id, project_id, kind, cause, tier, opened_at) VALUES (?, ?, ?, ?, ?, ?)", added);
            jdbc.batchUpdate("UPDATE workspace_dashboard_group SET tier = ? WHERE id = ? AND tier <> ?", kept);
            jdbc.batchUpdate("UPDATE workspace_dashboard_group SET resolved_at = ? WHERE id = ?",
                    open.values().stream().map(id -> new Object[] {Timestamp.from(now), id}).toList());
            breakdown(clientId, projectId, units);
        });
    }

    private void breakdown(UUID clientId, UUID projectId, List<Unit> units) {
        Map<UUID, UUID> brands = new HashMap<>();
        jdbc.query("SELECT id, brand_id FROM workspace_account WHERE client_id = ? AND project_id = ? AND brand_id IS NOT NULL", rs -> {
            brands.put(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class));
        }, clientId, projectId);
        Map<String, Map<UUID, Set<String>>> causes = new LinkedHashMap<>();
        for (Unit unit : units) {
            String cause = unit.kind() + "|" + unit.key();
            add(causes, "ACCOUNT", unit.accountId(), cause);
            add(causes, "BRAND", brands.get(unit.accountId()), cause);
            add(causes, "SELLER", unit.ownerId() == null ? NOBODY : unit.ownerId(), cause);
        }
        jdbc.update("DELETE FROM workspace_dashboard_breakdown WHERE client_id = ? AND project_id = ?", clientId, projectId);
        List<Object[]> rows = new ArrayList<>();
        causes.forEach((scope, byId) -> byId.forEach((id, found) -> rows.add(new Object[] {clientId, projectId, scope, id, found.size()})));
        jdbc.batchUpdate("INSERT INTO workspace_dashboard_breakdown (client_id, project_id, scope, scope_id, groups) VALUES (?, ?, ?, ?, ?)", rows);
    }

    private static void add(Map<String, Map<UUID, Set<String>>> causes, String scope, UUID id, String cause) {
        if (id != null) {
            causes.computeIfAbsent(scope, s -> new LinkedHashMap<>()).computeIfAbsent(id, i -> new LinkedHashSet<>()).add(cause);
        }
    }
}
