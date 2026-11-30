package com.thanhdatpb.listingguard.api.workspace.queue;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

/**
 * What the work queue reads (ADR-073 §2, §10): aggregate statements over the stored results, the statuses and the review, always for the projects the caller
 * may see. No table of its own caches a group, so a group is exactly what the data says when it is read; only ids, codes, counts, marks and times are read,
 * never a cell of a listing. Every statement starts from {@code client_id = ?}.
 */
@Repository
@QueueEnabled
public class QueueStore {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public QueueStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    private static UUID[] array(Collection<UUID> ids) {
        return ids.toArray(UUID[]::new);
    }

    // ------------------------------------------------------------------ the findings

    /** The key of the cause of a finding: a rule of a marketplace, or the watchlist entry or the mark of a trademark finding. */
    private static final String CAUSE_KEY = "CASE WHEN f.source = 'RULE' THEN f.pack || ':' || CASE WHEN f.pack = 'clone-leftover' THEN 'ANY' ELSE a.marketplace END "
            + "|| ':' || f.rule_id WHEN f.watchlist_entry IS NOT NULL THEN 'W:' || f.watchlist_entry::text WHEN f.mark IS NOT NULL THEN 'C:' || lower(f.mark) "
            + "ELSE 'X:' || f.rule_id END";

    private static final String CAUSE_KIND = "CASE WHEN f.source <> 'RULE' THEN 'MARK' WHEN f.level = 'error' THEN 'ERROR' ELSE 'WARNING' END";

    /**
     * Every finding that makes work in these projects, one row each: of a live, not stopped listing, of any level but INFO. A legacy {@code required_fields}
     * that the template's own finding of the same field says again is left out, as the page of a listing shows the two as one (ADR-071 §5).
     */
    private static final String HITS = "SELECT a.project_id, " + CAUSE_KIND + " AS kind, " + CAUSE_KEY + " AS cause, f.level, f.source, f.pack, f.rule_id, f.mark, "
            + "f.watchlist_entry, f.catalog_version, f.is_new, COALESCE(f.first_seen_at, au.audited_at) AS since, l.id, l.account_id, a.name AS account_name, "
            + "a.marketplace, l.sku, l.parent_sku, CASE WHEN a.marketplace = 'AMAZON' THEN COALESCE(l.parent_sku, l.sku) ELSE l.sku END AS family, "
            // whether the row is the parent of its set: a row without a parent that other rows of an Amazon account name as their parent
            + "(l.parent_sku IS NULL AND a.marketplace = 'AMAZON' AND (l.account_id, l.sku) IN (SELECT c.account_id, c.parent_sku FROM workspace_listing c "
            + "WHERE c.client_id = ? AND c.parent_sku IS NOT NULL AND c.deleted_at IS NULL)) AS is_parent "
            + "FROM workspace_listing_finding f "
            + "JOIN workspace_listing_audit au ON au.listing_id = f.listing_id AND au.client_id = f.client_id "
            + "JOIN workspace_listing l ON l.id = f.listing_id AND l.client_id = f.client_id AND l.deleted_at IS NULL AND l.discontinued_at IS NULL "
            + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
            + "WHERE f.client_id = ? AND a.project_id = ANY (?) AND f.level <> 'info' AND NOT (f.rule_id = 'required_fields' AND f.field IS NOT NULL "
            // the template's own finding of the field is an error, or the legacy finding is not one either
            + "AND ((f.listing_id, f.field) IN (SELECT t.listing_id, t.field FROM workspace_listing_finding t WHERE t.client_id = ? "
            + "AND t.rule_id = 'template_required_missing' AND t.level = 'error' AND t.field IS NOT NULL) OR (f.level <> 'error' AND (f.listing_id, f.field) IN "
            + "(SELECT t.listing_id, t.field FROM workspace_listing_finding t WHERE t.client_id = ? AND t.rule_id = 'template_required_missing' "
            + "AND t.field IS NOT NULL))))";

    /** The parameters of {@link #HITS}, in the order its question marks come. */
    private static List<Object> hitsArguments(UUID clientId, Collection<UUID> projectIds) {
        return new ArrayList<>(List.of(clientId, clientId, array(projectIds), clientId, clientId));
    }

    /** One unit for each set under each cause of the findings of these projects, with the root row of the set (a set without a parent: its first child). */
    public List<Unit> findingUnits(UUID clientId, Collection<UUID> projectIds) {
        return findingUnits(clientId, projectIds, null, null);
    }

    /** The same for one cause (the sets of an open group). */
    public List<Unit> findingUnits(UUID clientId, Collection<UUID> projectIds, Kind kind, String cause) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>();
        String sql = unitsSql(clientId, projectIds, kind, cause, args) + " ORDER BY u.project_id, u.kind, u.cause, u.account_name, u.family";
        List<Unit> found = new ArrayList<>();
        jdbc.query(sql, (RowCallbackHandler) rs -> {
            UUID rootId = rs.getObject("root_id", UUID.class);
            if (rootId == null) {
                return;
            }
            String entry = rs.getString("entry");
            String status = rs.getString("status");
            found.add(new Unit(rs.getObject("project_id", UUID.class), Kind.valueOf(rs.getString("kind")), rs.getString("cause"),
                    rs.getObject("account_id", UUID.class), rs.getString("account_name"), Marketplace.valueOf(rs.getString("marketplace")), rs.getString("family"),
                    rootId, rs.getString("root_sku"), status == null ? null : ListingStatus.valueOf(status), rs.getObject("owner_id", UUID.class), rs.getInt("rows"),
                    rs.getInt("children"), rs.getBoolean("high"), rs.getInt("fresh"), instant(rs.getObject("since", OffsetDateTime.class)), rs.getString("mark"),
                    entry == null ? null : UUID.fromString(entry), rs.getString("catalog_version"), rs.getString("source"), rs.getString("pack"),
                    rs.getString("rule_id"), 0));
        }, args.toArray());
        return found;
    }

    /**
     * What the queue, its chips and the count of the menu are made of: the sets of each cause already added up for each status and each person responsible, which
     * is all a group is scored and shown from, in a few hundred rows however many sets there are. The figures are those of {@link #findingUnits(UUID, Collection)}.
     */
    public List<Unit> findingSummary(UUID clientId, Collection<UUID> projectIds) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>();
        String sql = "SELECT d.project_id, d.kind, d.cause, d.status, d.owner_id, count(*) AS sets, sum(d.rows) AS rows, sum(d.children) AS children, "
                + "bool_or(d.high) AS high, sum(d.fresh) AS fresh, min(d.since) AS since, min(d.mark) AS mark, min(d.entry) AS entry, "
                + "max(d.catalog_version) AS catalog_version, min(d.source) AS source, min(d.pack) AS pack, min(d.rule_id) AS rule_id, "
                + "min(d.marketplace) AS marketplace FROM (" + unitsSql(clientId, projectIds, null, null, args) + ") d WHERE d.root_id IS NOT NULL "
                + "GROUP BY d.project_id, d.kind, d.cause, d.status, d.owner_id ORDER BY d.project_id, d.kind, d.cause, d.status, d.owner_id";
        List<Unit> found = new ArrayList<>();
        jdbc.query(sql, (RowCallbackHandler) rs -> {
            String entry = rs.getString("entry");
            String status = rs.getString("status");
            found.add(Unit.summary(rs.getObject("project_id", UUID.class), Kind.valueOf(rs.getString("kind")), rs.getString("cause"),
                    Marketplace.valueOf(rs.getString("marketplace")), status == null ? null : ListingStatus.valueOf(status), rs.getObject("owner_id", UUID.class),
                    rs.getInt("sets"), rs.getInt("rows"), rs.getInt("children"), rs.getBoolean("high"), rs.getInt("fresh"),
                    instant(rs.getObject("since", OffsetDateTime.class)), rs.getString("mark"), entry == null ? null : UUID.fromString(entry),
                    rs.getString("catalog_version"), rs.getString("source"), rs.getString("pack"), rs.getString("rule_id")));
        }, args.toArray());
        return found;
    }

    private static String unitsSql(UUID clientId, Collection<UUID> projectIds, Kind kind, String cause, List<Object> args) {
        args.addAll(hitsArguments(clientId, projectIds));
        String filter = "";
        if (kind != null) {
            filter = " WHERE h.kind = ? AND h.cause = ?";
            args.add(kind.name());
            args.add(cause);
        }
        args.add(clientId);
        args.add(clientId);
        return "SELECT u.*, COALESCE(r.id, o.id) AS root_id, COALESCE(r.sku, o.sku) AS root_sku, COALESCE(r.status, o.status) AS status, "
                + "COALESCE(r.owner_account_id, o.owner_account_id) AS owner_id FROM (SELECT h.project_id, h.kind, h.cause, h.account_id, h.account_name, h.marketplace, "
                + "h.family, count(DISTINCT h.id) AS rows, count(DISTINCT h.id) FILTER (WHERE NOT h.is_parent) AS children, bool_or(h.level = 'high') AS high, "
                + "count(DISTINCT h.id) FILTER (WHERE h.is_new) AS fresh, min(h.since) AS since, min(h.mark) AS mark, min(h.watchlist_entry::text) AS entry, "
                + "max(h.catalog_version) AS catalog_version, min(h.source) AS source, min(h.pack) AS pack, min(h.rule_id) AS rule_id "
                + "FROM (" + HITS + ") h" + filter + " GROUP BY h.project_id, h.kind, h.cause, h.account_id, h.account_name, h.marketplace, h.family) u "
                + "LEFT JOIN workspace_listing r ON r.client_id = ? AND r.account_id = u.account_id AND r.sku = u.family AND r.deleted_at IS NULL "
                + "LEFT JOIN LATERAL (SELECT x.id, x.sku, x.status, x.owner_account_id FROM workspace_listing x WHERE r.id IS NULL AND x.client_id = ? "
                + "AND x.account_id = u.account_id AND x.parent_sku = u.family AND x.deleted_at IS NULL ORDER BY x.sku LIMIT 1) o ON TRUE";
    }

    /** The stored settings of a project, for a read made without a person. */
    public Map<String, String> settings(UUID clientId, UUID projectId) {
        Map<String, String> found = new HashMap<>();
        jdbc.query("SELECT setting_key, setting_value FROM workspace_project_setting WHERE client_id = ? AND project_id = ?",
                (RowCallbackHandler) rs -> found.put(rs.getString(1), rs.getString(2)), clientId, projectId);
        return found;
    }

    /** When a listing of these projects was last audited: the newest result of each account, each answered by its index. */
    public Instant lastAudited(UUID clientId, Collection<UUID> projectIds) {
        if (projectIds.isEmpty()) {
            return null;
        }
        return instant(jdbc.queryForObject("SELECT max(x.audited_at) FROM workspace_account a CROSS JOIN LATERAL (SELECT au.audited_at FROM "
                + "workspace_listing_audit au WHERE au.client_id = a.client_id AND au.account_id = a.id ORDER BY au.audited_at DESC LIMIT 1) x "
                + "WHERE a.client_id = ? AND a.project_id = ANY (?)", OffsetDateTime.class, clientId, array(projectIds)));
    }

    /** One listing a cause is on: what a bulk fix of the group starts from. */
    public record HitListing(UUID listingId, UUID accountId, String family, UUID rootOwnerId, String field, String message, Long position, String inputHash) {
    }

    /** The listings (each once per finding) a cause is on, in the order of their account, set and SKU. */
    public List<HitListing> hitListings(UUID clientId, UUID projectId, Kind kind, String cause) {
        List<Object> hitArguments = hitsArguments(clientId, List.of(projectId));
        hitArguments.addAll(List.of(clientId, kind.name(), cause));
        String sql = "SELECT h.id, h.account_id, h.family, r.owner_account_id AS root_owner, f.field, f.message, f.position, au.input_hash FROM (" + HITS + ") h "
                + "JOIN workspace_listing_finding f ON f.client_id = ? AND f.listing_id = h.id AND f.rule_id = h.rule_id AND f.level = h.level "
                + "JOIN workspace_listing_audit au ON au.listing_id = f.listing_id AND au.client_id = f.client_id "
                + "LEFT JOIN workspace_listing r ON r.client_id = f.client_id AND r.account_id = h.account_id AND r.sku = h.family AND r.deleted_at IS NULL "
                + "WHERE h.kind = ? AND h.cause = ? ORDER BY h.account_name, h.family, h.sku, f.position";
        List<HitListing> found = new ArrayList<>();
        jdbc.query(sql, (RowCallbackHandler) rs -> {
            String hash = rs.getString("input_hash");
            found.add(new HitListing(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class), rs.getString("family"),
                    rs.getObject("root_owner", UUID.class), rs.getString("field"), rs.getString("message"), rs.getLong("position"),
                    hash == null ? null : hash.strip()));
        }, hitArguments.toArray());
        return found;
    }

    // ------------------------------------------------------------------ the sets that are not drafts

    /** The figures of one set whose root is not a draft: how many rows are not approved, approved but not exported, or not exported as they are. */
    public record Flow(UUID projectId, UUID accountId, String accountName, Marketplace marketplace, String family, UUID rootId, ListingStatus status, UUID ownerId,
                       int rows, int unapproved, int unapprovedChildren, Instant unapprovedSince, int pending, int pendingChildren, Instant pendingSince,
                       int unexported, int unexportedChildren, Instant unexportedSince, Instant sentAt, Instant sentBackAt) {
    }

    private static final String UNAPPROVED = "m.discontinued_at IS NULL AND m.approved_hash IS DISTINCT FROM m.content_hash";
    /** Approved as it is and not exported as it is, or stopped after its export so the marketplace still has it (ADR-070 §5). */
    private static final String PENDING = "(m.discontinued_at IS NULL AND m.approved_hash = m.content_hash AND m.exported_hash IS DISTINCT FROM m.content_hash) "
            + "OR (m.discontinued_at IS NOT NULL AND m.exported_hash IS NOT NULL AND (m.exported_at IS NULL OR m.exported_at < m.discontinued_at))";
    private static final String UNEXPORTED = "m.discontinued_at IS NULL AND m.exported_hash IS DISTINCT FROM m.content_hash";

    public List<Flow> flows(UUID clientId, Collection<UUID> projectIds) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        String member = "m.content_hash, m.approved_hash, m.approved_at, m.exported_hash, m.exported_at, m.discontinued_at, m.updated_at";
        String sql = "WITH root AS (SELECT l.id, l.account_id, l.sku, l.status, l.owner_account_id, a.project_id, a.name AS account_name, a.marketplace "
                + "FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id WHERE l.client_id = ? "
                + "AND l.deleted_at IS NULL AND l.status <> 'DRAFT' AND a.project_id = ANY (?) AND (l.parent_sku IS NULL OR a.marketplace <> 'AMAZON')), "
                // two branches, each answered by its index: the row itself, and the rows that name it as their parent (Amazon only)
                + "member AS (SELECT r.id AS root_id, TRUE AS own, " + member + " FROM root r JOIN workspace_listing m ON m.id = r.id "
                + "UNION ALL SELECT r.id, FALSE, " + member + " FROM root r JOIN workspace_listing m ON m.account_id = r.account_id AND m.parent_sku = r.sku "
                + "AND m.client_id = ? AND m.deleted_at IS NULL AND m.id <> r.id WHERE r.marketplace = 'AMAZON'), "
                + "fig AS (SELECT m.root_id, count(*) AS rows, "
                + "count(*) FILTER (WHERE " + UNAPPROVED + ") AS unapproved, count(*) FILTER (WHERE NOT m.own AND " + UNAPPROVED + ") AS unapproved_kids, "
                + "min(m.updated_at) FILTER (WHERE " + UNAPPROVED + ") AS unapproved_since, "
                + "count(*) FILTER (WHERE " + PENDING + ") AS pending, count(*) FILTER (WHERE NOT m.own AND (" + PENDING + ")) AS pending_kids, "
                + "min(COALESCE(m.approved_at, m.updated_at)) FILTER (WHERE " + PENDING + ") AS pending_since, "
                + "count(*) FILTER (WHERE " + UNEXPORTED + ") AS unexported, count(*) FILTER (WHERE NOT m.own AND " + UNEXPORTED + ") AS unexported_kids, "
                + "min(m.updated_at) FILTER (WHERE " + UNEXPORTED + ") AS unexported_since FROM member m GROUP BY m.root_id) "
                + "SELECT root.*, fig.rows, fig.unapproved, fig.unapproved_kids, fig.unapproved_since, fig.pending, fig.pending_kids, fig.pending_since, "
                + "fig.unexported, fig.unexported_kids, fig.unexported_since, w.submitted_at, CASE WHEN root.status = 'CHANGES_REQUESTED' THEN "
                + "(SELECT x.decided_at FROM workspace_review x WHERE x.client_id = ? AND x.root_listing_id = root.id AND x.outcome = 'CHANGES_REQUESTED' "
                + "ORDER BY x.submitted_at DESC LIMIT 1) END AS sent_back_at FROM root JOIN fig ON fig.root_id = root.id "
                + "LEFT JOIN workspace_review w ON w.client_id = ? AND w.root_listing_id = root.id AND w.outcome = 'PENDING' "
                + "WHERE fig.unapproved > 0 OR fig.pending > 0 OR fig.unexported > 0 OR root.status IN ('IN_REVIEW', 'CHANGES_REQUESTED') "
                + "ORDER BY root.project_id, root.account_name, root.sku";
        return jdbc.query(sql, (rs, n) -> new Flow(rs.getObject("project_id", UUID.class), rs.getObject("account_id", UUID.class), rs.getString("account_name"),
                Marketplace.valueOf(rs.getString("marketplace")), rs.getString("sku"), rs.getObject("id", UUID.class), ListingStatus.valueOf(rs.getString("status")),
                rs.getObject("owner_account_id", UUID.class), rs.getInt("rows"), rs.getInt("unapproved"), rs.getInt("unapproved_kids"),
                instant(rs.getObject("unapproved_since", OffsetDateTime.class)), rs.getInt("pending"), rs.getInt("pending_kids"),
                instant(rs.getObject("pending_since", OffsetDateTime.class)), rs.getInt("unexported"), rs.getInt("unexported_kids"),
                instant(rs.getObject("unexported_since", OffsetDateTime.class)), instant(rs.getObject("submitted_at", OffsetDateTime.class)),
                instant(rs.getObject("sent_back_at", OffsetDateTime.class))), clientId, array(projectIds), clientId, clientId, clientId);
    }

    /** A set with comments nobody resolved. */
    public record Commented(UUID projectId, UUID accountId, String accountName, Marketplace marketplace, String family, UUID rootId, ListingStatus status,
                            UUID ownerId, int comments, int rows, int children, Instant since) {
    }

    public List<Commented> commented(UUID clientId, Collection<UUID> projectIds) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT a.project_id, r.account_id, a.name AS account_name, a.marketplace, r.sku, r.id AS root_id, r.status, r.owner_account_id, "
                        + "count(*) AS comments, count(DISTINCT c.listing_id) AS rows, count(DISTINCT c.listing_id) FILTER (WHERE c.listing_id <> r.id) AS children, "
                        + "min(c.created_at) AS since FROM workspace_review_comment c JOIN workspace_listing r ON r.id = c.root_listing_id AND r.client_id = c.client_id "
                        + "AND r.deleted_at IS NULL JOIN workspace_account a ON a.id = r.account_id AND a.client_id = r.client_id WHERE c.client_id = ? "
                        + "AND c.resolved_at IS NULL AND c.reply_to IS NULL AND a.project_id = ANY (?) "
                        + "GROUP BY a.project_id, r.account_id, a.name, a.marketplace, r.sku, r.id, r.status, r.owner_account_id ORDER BY a.project_id, a.name, r.sku",
                (rs, n) -> new Commented(rs.getObject("project_id", UUID.class), rs.getObject("account_id", UUID.class), rs.getString("account_name"),
                        Marketplace.valueOf(rs.getString("marketplace")), rs.getString("sku"), rs.getObject("root_id", UUID.class),
                        ListingStatus.valueOf(rs.getString("status")), rs.getObject("owner_account_id", UUID.class), rs.getInt("comments"), rs.getInt("rows"),
                        rs.getInt("children"), instant(rs.getObject("since", OffsetDateTime.class))), clientId, array(projectIds));
    }

    // ------------------------------------------------------------------ the audit at work

    /** An audit of an account of these projects that waits or runs, with how much of it is done. */
    public record Running(String reason, String status, int total, int processed) {
    }

    public List<Running> running(UUID clientId, Collection<UUID> projectIds) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        // a run that waits has no total yet: its listings, or the live listings of its account
        return jdbc.query("SELECT r.reason, r.status, CASE WHEN r.total > 0 THEN r.total WHEN r.listing_ids IS NOT NULL THEN cardinality(r.listing_ids) ELSE "
                        + "(SELECT count(*) FROM workspace_listing l WHERE l.client_id = r.client_id AND l.account_id = r.account_id AND l.deleted_at IS NULL) END AS total, "
                        + "r.done + r.skipped + r.failed AS processed FROM workspace_audit_run r JOIN workspace_account a ON a.id = r.account_id "
                        + "AND a.client_id = r.client_id WHERE r.client_id = ? AND r.status IN ('QUEUED', 'RUNNING') AND a.project_id = ANY (?) ORDER BY r.created_at",
                (rs, n) -> new Running(rs.getString("reason"), rs.getString("status"), rs.getInt("total"), rs.getInt("processed")), clientId, array(projectIds));
    }

    // ------------------------------------------------------------------ the trademark evidence

    /** A watchlist entry as it is stored, of the client's list ({@code projectId} null) or of a project's. */
    public record WatchEntry(UUID id, UUID projectId, String mark, List<String> aliases, String serial, String note, String addedBy, Instant addedAt,
                             boolean enabled) {
    }

    public Map<UUID, WatchEntry> watchEntries(UUID clientId, Collection<UUID> ids) {
        Map<UUID, WatchEntry> found = new HashMap<>();
        if (ids.isEmpty()) {
            return found;
        }
        String columns = "id, mark, aliases, serial_number, note, added_by, added_at, enabled";
        jdbc.query("SELECT " + columns + ", NULL::uuid AS project_id FROM trademark_watchlist_entry WHERE client_id = ? AND id = ANY (?) UNION ALL SELECT " + columns
                + ", project_id FROM workspace_project_watchlist_entry WHERE client_id = ? AND id = ANY (?)", (RowCallbackHandler) rs -> {
            java.sql.Array aliases = rs.getArray("aliases");
            List<String> list = aliases == null ? List.of() : List.of((String[]) aliases.getArray());
            found.put(rs.getObject("id", UUID.class), new WatchEntry(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("mark"),
                    list, rs.getString("serial_number"), rs.getString("note"), rs.getString("added_by"), instant(rs.getObject("added_at", OffsetDateTime.class)),
                    rs.getBoolean("enabled")));
        }, clientId, array(ids), clientId, array(ids));
        return found;
    }

    /** What the catalog of a version says of a mark (its normalized form). */
    public record CatalogEntry(String display, List<Integer> classes, String status, String sourceId) {
    }

    public Optional<CatalogEntry> catalogEntry(String version, String normalized) {
        if (version == null || normalized == null || normalized.isBlank()) {
            return Optional.empty();
        }
        return jdbc.query("SELECT e.display, e.nice_classes, e.status, e.source_id FROM trademark_entry e JOIN trademark_catalog_version v ON v.id = e.catalog_version_id "
                + "WHERE v.version = ? AND e.normalized = ? LIMIT 1", (rs, n) -> {
            java.sql.Array classes = rs.getArray("nice_classes");
            List<Integer> list = new ArrayList<>();
            if (classes != null) {
                for (Object value : (Object[]) classes.getArray()) {
                    list.add(((Number) value).intValue());
                }
            }
            return new CatalogEntry(rs.getString("display"), list, rs.getString("status"), rs.getString("source_id"));
        }, version, normalized).stream().findFirst();
    }

    // ------------------------------------------------------------------ the verdicts, and the changes of level that followed them

    /** The verdicts of a rule in a project since {@code since}, as the page of the rule profile counts them (ADR-067 §8, ADR-068 §5): {all, false positives, from the workspace}. */
    public long[] verdictCounts(UUID clientId, UUID projectId, String pack, String marketplace, String ruleId, Instant since) {
        long[] counts = new long[3];
        jdbc.query("SELECT count(*) AS n, count(*) FILTER (WHERE v.verdict = 'FALSE_POSITIVE') AS fp, TRUE AS workspace FROM workspace_finding_verdict v "
                + "JOIN workspace_listing l ON l.id = v.listing_id AND l.client_id = v.client_id JOIN workspace_account a ON a.id = l.account_id "
                + "AND a.client_id = l.client_id WHERE v.client_id = ? AND a.project_id = ? AND v.pack_id = ? AND v.rule_id = ? AND (? = 'ANY' OR v.marketplace = ?) "
                + "AND v.updated_at >= ? UNION ALL SELECT count(*), count(*) FILTER (WHERE verdict = 'FALSE_POSITIVE'), FALSE FROM finding_verdict WHERE client_id = ? "
                + "AND pack_id = ? AND pack_id = 'listing-rules' AND rule_id = ? AND marketplace_code = ? AND updated_at >= ?", (RowCallbackHandler) rs -> {
            counts[0] += rs.getLong("n");
            counts[1] += rs.getLong("fp");
            if (rs.getBoolean("workspace")) {
                counts[2] += rs.getLong("n");
            }
        }, clientId, projectId, pack, ruleId, marketplace, marketplace, Timestamp.from(since), clientId, pack, ruleId, marketplace, Timestamp.from(since));
        return counts;
    }

    /** One of the newest verdicts of a rule on the workspace's listings of a project. */
    public record RecentVerdict(String verdict, String note, UUID by, Instant at, UUID listingId, String sku) {
    }

    public List<RecentVerdict> recentVerdicts(UUID clientId, UUID projectId, String pack, String marketplace, String ruleId, int limit) {
        return jdbc.query("SELECT v.verdict, v.note, v.account_id, v.updated_at, l.id AS listing_id, l.sku FROM workspace_finding_verdict v "
                        + "JOIN workspace_listing l ON l.id = v.listing_id AND l.client_id = v.client_id AND l.deleted_at IS NULL JOIN workspace_account a "
                        + "ON a.id = l.account_id AND a.client_id = l.client_id WHERE v.client_id = ? AND a.project_id = ? AND v.pack_id = ? AND v.rule_id = ? "
                        + "AND (? = 'ANY' OR v.marketplace = ?) ORDER BY v.updated_at DESC, v.id DESC LIMIT ?",
                (rs, n) -> new RecentVerdict(rs.getString("verdict"), rs.getString("note"), rs.getObject("account_id", UUID.class),
                        instant(rs.getObject("updated_at", OffsetDateTime.class)), rs.getObject("listing_id", UUID.class), rs.getString("sku")),
                clientId, projectId, pack, ruleId, marketplace, marketplace, limit);
    }

    /** A change of the level of a rule that came with "false positive" verdicts; {@code yours} when the viewer gave one of them before it. */
    public record RuleChange(UUID projectId, String ruleKey, String from, String to, String reason, UUID by, Instant at, int falsePositives, boolean yours) {
    }

    public List<RuleChange> ruleChanges(UUID clientId, Collection<UUID> projectIds, UUID viewer, Instant since, int limit) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        // the key of a rule is pack:marketplace:ruleId; the verdicts name the same three
        String yours = "EXISTS (SELECT 1 FROM workspace_finding_verdict v JOIN workspace_listing l ON l.id = v.listing_id AND l.client_id = v.client_id "
                + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id WHERE v.client_id = e.client_id AND v.account_id = ? "
                + "AND v.verdict = 'FALSE_POSITIVE' AND a.project_id = e.project_id AND v.created_at <= e.created_at AND v.pack_id = split_part(e.rule_key, ':', 1) "
                + "AND v.rule_id = split_part(e.rule_key, ':', 3) AND (split_part(e.rule_key, ':', 2) = 'ANY' OR v.marketplace = split_part(e.rule_key, ':', 2))) "
                + "OR EXISTS (SELECT 1 FROM finding_verdict w WHERE w.client_id = e.client_id AND w.account_id = ? AND w.verdict = 'FALSE_POSITIVE' "
                + "AND w.created_at <= e.created_at AND w.pack_id = split_part(e.rule_key, ':', 1) AND w.rule_id = split_part(e.rule_key, ':', 3) "
                + "AND w.marketplace_code = split_part(e.rule_key, ':', 2))";
        return jdbc.query("SELECT e.project_id, e.rule_key, e.from_level, e.to_level, e.reason, e.created_by, e.created_at, e.false_positives, (" + yours + ") AS yours "
                        + "FROM workspace_rule_event e WHERE e.client_id = ? AND e.project_id = ANY (?) AND e.kind = 'LEVEL' AND e.false_positives > 0 "
                        + "AND e.created_at >= ? ORDER BY e.created_at DESC, e.id DESC LIMIT ?",
                (rs, n) -> new RuleChange(rs.getObject("project_id", UUID.class), rs.getString("rule_key"), rs.getString("from_level"), rs.getString("to_level"),
                        rs.getString("reason"), rs.getObject("created_by", UUID.class), instant(rs.getObject("created_at", OffsetDateTime.class)),
                        rs.getInt("false_positives"), rs.getBoolean("yours")), viewer, viewer, clientId, array(projectIds), Timestamp.from(since), limit);
    }

    /** Keeps the count of "false positive" verdicts on the history line of a change of level (ADR-073 §8). */
    public void keepFalsePositives(UUID clientId, UUID projectId, String ruleKey, int profileVersion, long falsePositives) {
        jdbc.update("UPDATE workspace_rule_event SET false_positives = ? WHERE client_id = ? AND project_id = ? AND rule_key = ? AND profile_version = ? "
                + "AND kind = 'LEVEL'", (int) Math.min(Integer.MAX_VALUE, falsePositives), clientId, projectId, ruleKey, profileVersion);
    }

    // ------------------------------------------------------------------ the sets of an open group, and what a person chose

    /** What the rows of an open group say of each of its sets. */
    public record SetInfo(String title, Instant updatedAt) {
    }

    public Map<UUID, SetInfo> setInfo(UUID clientId, Collection<UUID> rootIds) {
        Map<UUID, SetInfo> found = new LinkedHashMap<>();
        if (rootIds.isEmpty()) {
            return found;
        }
        jdbc.query("SELECT id, title, updated_at FROM workspace_listing WHERE client_id = ? AND id = ANY (?) AND deleted_at IS NULL", (RowCallbackHandler) rs ->
                found.put(rs.getObject("id", UUID.class), new SetInfo(rs.getString("title"), instant(rs.getObject("updated_at", OffsetDateTime.class)))), clientId,
                array(rootIds));
        return found;
    }

    public Optional<String> startPage(UUID clientId, UUID accountId) {
        return jdbc.query("SELECT start_page FROM workspace_queue_pref WHERE client_id = ? AND account_id = ?", (rs, n) -> rs.getString(1), clientId, accountId)
                .stream().findFirst();
    }

    public void putStartPage(UUID clientId, UUID accountId, String page) {
        jdbc.update("INSERT INTO workspace_queue_pref (account_id, client_id, start_page, updated_at) VALUES (?, ?, ?, ?) ON CONFLICT (account_id) DO UPDATE "
                + "SET start_page = EXCLUDED.start_page, updated_at = EXCLUDED.updated_at WHERE workspace_queue_pref.client_id = EXCLUDED.client_id", accountId,
                clientId, page, Timestamp.from(clock.instant()));
    }

    /** The live listings of the accounts of a project, or of one account of it. */
    public List<UUID> projectListings(UUID clientId, UUID projectId, UUID accountId, int limit) {
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        args.add(projectId);
        String account = "";
        if (accountId != null) {
            account = " AND a.id = ?";
            args.add(accountId);
        }
        args.add(limit);
        return jdbc.queryForList("SELECT l.id FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE l.client_id = ? AND a.project_id = ? AND l.deleted_at IS NULL AND l.discontinued_at IS NULL" + account + " ORDER BY a.name, l.sku LIMIT ?",
                UUID.class, args.toArray());
    }

    public long countProjectListings(UUID clientId, UUID projectId, UUID accountId) {
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        args.add(projectId);
        String account = "";
        if (accountId != null) {
            account = " AND a.id = ?";
            args.add(accountId);
        }
        return jdbc.queryForObject("SELECT count(*) FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE l.client_id = ? AND a.project_id = ? AND l.deleted_at IS NULL AND l.discontinued_at IS NULL" + account, Long.class, args.toArray());
    }

    /**
     * The findings of one rule on the listings of a project, by their level now: what a change of the rule's level would move (ADR-073 §5). {@code noError}:
     * listings with no error at all (they would be held back if the rule became an error); {@code onlyThisRule}: listings whose errors are all this rule's
     * (they would stop being held back if the rule stopped being an error).
     */
    public record RuleFindings(String level, long findings, long listings, long sets, long noError, long onlyThisRule) {
    }

    public List<RuleFindings> ruleFindings(UUID clientId, UUID projectId, String pack, String marketplace, String ruleId) {
        return jdbc.query("SELECT x.level, sum(x.n) AS findings, count(*) AS listings, count(DISTINCT (x.account_id, x.family)) AS sets, "
                        + "count(*) FILTER (WHERE x.error_count = 0) AS no_error, count(*) FILTER (WHERE x.level = 'error' AND x.error_count <= x.n) AS only_this "
                        + "FROM (SELECT f.level, l.id, l.account_id, CASE WHEN a.marketplace = 'AMAZON' THEN COALESCE(l.parent_sku, l.sku) ELSE l.sku END AS family, "
                        + "au.error_count, count(*) AS n FROM workspace_listing_finding f JOIN workspace_listing_audit au ON au.listing_id = f.listing_id "
                        + "AND au.client_id = f.client_id JOIN workspace_listing l ON l.id = f.listing_id AND l.client_id = f.client_id AND l.deleted_at IS NULL "
                        + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id WHERE f.client_id = ? AND a.project_id = ? AND f.pack = ? "
                        + "AND f.rule_id = ? AND f.source = 'RULE' AND (? = 'ANY' OR a.marketplace = ?) GROUP BY f.level, l.id, l.account_id, 4, au.error_count) x "
                        + "GROUP BY x.level ORDER BY x.level",
                (rs, n) -> new RuleFindings(rs.getString("level"), rs.getLong("findings"), rs.getLong("listings"), rs.getLong("sets"), rs.getLong("no_error"),
                        rs.getLong("only_this")), clientId, projectId, pack, ruleId, marketplace, marketplace);
    }
}
