package com.thanhdatpb.listingguard.api.workspace.dashboard;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

/**
 * What a board reads (ADR-074 §5): the tables of V71, and beside them what a table of counts cannot hold, each from a small table of events: how long the sets
 * that wait have waited and how long the decided ones did (a median is not a sum), who leads a project and what the templates state. Every statement starts from
 * {@code client_id = ?} and reads only the projects the caller may show; no listing is read.
 */
@Repository
@DashboardsEnabled
public class DashboardReader {

    private final JdbcTemplate jdbc;
    private final DashboardProperties properties;

    public DashboardReader(JdbcTemplate jdbc, DashboardProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    private static UUID[] array(Collection<UUID> ids) {
        return ids.toArray(UUID[]::new);
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    // ------------------------------------------------------------------ the counts

    /** Which of the three readings of the counts a row is of. */
    public enum Part {
        /** how things stand, as the newest count of each account has it */
        NOW,
        /** what happened from the first day of the period */
        PERIOD,
        /** the verdicts of the days the rule profiles count their false positives over */
        FEEDBACK
    }

    /** One count: of an account and a person ({@code NOW}, {@code PERIOD}), or of a project alone ({@code FEEDBACK}). */
    public record Count(Part part, UUID projectId, UUID accountId, UUID ownerId, String metric, String dim, long value) {
    }

    public List<Count> counts(UUID clientId, Collection<UUID> projectIds, LocalDate periodStart, LocalDate feedbackStart) {
        String sql = "SELECT 'NOW', c.project_id, c.account_id, c.owner_id, c.metric, c.dim, c.value FROM workspace_dashboard_state s "
                + "JOIN workspace_dashboard_count c ON c.account_id = s.account_id AND c.day = s.snapshot_day AND c.client_id = s.client_id "
                + "WHERE s.client_id = ? AND s.project_id = ANY (?) AND c.metric IN (" + DashboardRollupStore.GAUGES + ") UNION ALL "
                + "SELECT 'PERIOD', project_id, account_id, owner_id, metric, dim, sum(value) FROM workspace_dashboard_count WHERE client_id = ? "
                + "AND project_id = ANY (?) AND day >= ? AND metric IN (" + DashboardRollupStore.FLOWS + ") GROUP BY project_id, account_id, owner_id, metric, dim "
                + "UNION ALL SELECT 'FEEDBACK', project_id, NULL, NULL, metric, dim, sum(value) FROM workspace_dashboard_count WHERE client_id = ? "
                + "AND project_id = ANY (?) AND day >= ? AND metric IN ('verdicts', 'false_positive') GROUP BY project_id, metric, dim";
        UUID[] projects = array(projectIds);
        return jdbc.query(sql, (rs, n) -> new Count(Part.valueOf(rs.getString(1)), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6), rs.getLong(7)), clientId, projects, clientId, projects, Date.valueOf(periodStart),
                clientId, projects, Date.valueOf(feedbackStart));
    }

    /**
     * How many accounts of these projects have been counted, when the oldest of those counts was made, and the projects of the client that have a lead (one
     * statement, for a page that is held to a number of them).
     */
    public record Freshness(int accounts, int counted, Instant oldest, Set<UUID> led) {

        public boolean complete() {
            return counted >= accounts;
        }
    }

    public Freshness freshness(UUID clientId, Collection<UUID> projectIds) {
        return jdbc.queryForObject("SELECT count(a.id), count(s.account_id), min(s.computed_at), (SELECT string_agg(DISTINCT m.project_id::text, ',') "
                + "FROM workspace_project_member m WHERE m.client_id = ? AND m.role = 'LEAD' AND m.enabled) FROM workspace_account a LEFT JOIN workspace_dashboard_state s "
                + "ON s.account_id = a.id AND s.client_id = a.client_id WHERE a.client_id = ? AND a.project_id = ANY (?)",
                (rs, n) -> new Freshness(rs.getInt(1), rs.getInt(2), instant(rs.getObject(3, OffsetDateTime.class)),
                        rs.getString(4) == null ? Set.of() : Arrays.stream(rs.getString(4).split(",")).map(UUID::fromString).collect(Collectors.toSet())),
                clientId, clientId, array(projectIds));
    }

    /** One week (its Monday) of one figure of the trend. */
    public record Week(LocalDate week, String metric, long value) {
    }

    /** The figures of the trend, week by week from the Monday {@code from}: the review, the exports, the new trademark risks and the groups of work resolved. */
    public List<Week> weeks(UUID clientId, Collection<UUID> projectIds, LocalDate from) {
        UUID[] projects = array(projectIds);
        String zone = properties.zone().getId();
        Timestamp start = Timestamp.from(from.atStartOfDay(properties.zone()).toInstant());
        String week = "date_trunc('week', %s AT TIME ZONE ?)::date";
        String sql = "SELECT date_trunc('week', day)::date, metric, sum(value) FROM workspace_dashboard_count WHERE client_id = ? AND project_id = ANY (?) "
                + "AND day >= ? AND metric IN ('sent', 'approved', 'sent_back', 'export_sets') GROUP BY 1, 2 UNION ALL "
                + "SELECT " + week.formatted("opened_at") + ", 'risk_new', count(DISTINCT listing_id) FROM workspace_dashboard_risk WHERE client_id = ? "
                + "AND project_id = ANY (?) AND opened_at >= ? GROUP BY 1 UNION ALL "
                + "SELECT " + week.formatted("resolved_at") + ", 'risk_resolved', count(DISTINCT listing_id) FROM workspace_dashboard_risk WHERE client_id = ? "
                + "AND project_id = ANY (?) AND resolved_at >= ? AND resolution <> 'REMOVED' GROUP BY 1 UNION ALL "
                + "SELECT " + week.formatted("resolved_at") + ", 'groups_resolved', count(*) FROM workspace_dashboard_group WHERE client_id = ? "
                + "AND project_id = ANY (?) AND resolved_at >= ? GROUP BY 1";
        return jdbc.query(sql, (rs, n) -> new Week(rs.getDate(1).toLocalDate(), rs.getString(2), rs.getLong(3)), clientId, projects, Date.valueOf(from), zone,
                clientId, projects, start, zone, clientId, projects, start, zone, clientId, projects, start);
    }

    /** The groups of work of a project at one level: open now, and resolved since the start of the period. */
    public record Tiered(UUID projectId, String tier, long open, long resolved) {
    }

    /** The sets of a project that wait for a reviewer now, as the review queue lists them: how many, how long the middle one and the oldest have waited. */
    public record Waiting(UUID projectId, long sets, long medianSeconds, long oldestSeconds) {
    }

    /** The work of some projects: the groups by level and the sets that wait. */
    public record Work(List<Tiered> groups, List<Waiting> waiting) {
    }

    /** The groups of work of these projects since the start of the period, and the sets that wait at {@code now}, in one statement. */
    public Work work(UUID clientId, Collection<UUID> projectIds, Instant since, Instant now) {
        Timestamp at = Timestamp.from(now);
        Timestamp from = Timestamp.from(since);
        UUID[] projects = array(projectIds);
        List<Tiered> groups = new ArrayList<>();
        List<Waiting> waiting = new ArrayList<>();
        jdbc.query("SELECT project_id, tier, count(*) FILTER (WHERE resolved_at IS NULL), count(*) FILTER (WHERE resolved_at >= ?), 0::bigint "
                + "FROM workspace_dashboard_group WHERE client_id = ? AND project_id = ANY (?) AND (resolved_at IS NULL OR resolved_at >= ?) GROUP BY project_id, tier "
                + "UNION ALL SELECT r.project_id, NULL, count(*), "
                + "round(percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM ?::timestamptz - r.submitted_at)))::bigint, "
                + "round(max(extract(epoch FROM ?::timestamptz - r.submitted_at)))::bigint FROM workspace_review r JOIN workspace_listing root "
                + "ON root.id = r.root_listing_id AND root.client_id = r.client_id AND root.deleted_at IS NULL WHERE r.client_id = ? AND r.project_id = ANY (?) "
                + "AND r.outcome = 'PENDING' GROUP BY r.project_id", (RowCallbackHandler) rs -> {
                    UUID project = rs.getObject(1, UUID.class);
                    String tier = rs.getString(2);
                    if (tier == null) {
                        waiting.add(new Waiting(project, rs.getLong(3), rs.getLong(4), rs.getLong(5)));
                    } else {
                        groups.add(new Tiered(project, tier, rs.getLong(3), rs.getLong(4)));
                    }
                }, from, clientId, projects, from, at, at, clientId, projects);
        return new Work(List.copyOf(groups), List.copyOf(waiting));
    }

    /**
     * One account, brand or seller ({@code scope}: {@code ACCOUNT}, {@code BRAND}, {@code SELLER}) of a project: how many open groups of work touch it, how many
     * reviews of the period were decided and how long the middle one waited for its decision (a seller: who sent the set; {@code -1}: none was decided).
     */
    public record Detail(String scope, UUID id, int groups, long decided, long medianSeconds) {
    }

    public List<Detail> details(UUID clientId, UUID projectId, Instant since) {
        String sql = "WITH waited AS (SELECT v.scope, v.id, count(*) AS decided, percentile_cont(0.5) WITHIN GROUP (ORDER BY v.seconds) AS median "
                + "FROM (SELECT r.account_id, a.brand_id, r.submitted_by, extract(epoch FROM r.decided_at - r.submitted_at) AS seconds FROM workspace_review r "
                + "JOIN workspace_account a ON a.id = r.account_id AND a.client_id = r.client_id WHERE r.client_id = ? AND r.project_id = ? AND r.decided_at >= ? "
                + "AND r.outcome IN ('APPROVED', 'CHANGES_REQUESTED')) d CROSS JOIN LATERAL (VALUES ('ACCOUNT', d.account_id, d.seconds), "
                + "('BRAND', d.brand_id, d.seconds), ('SELLER', d.submitted_by, d.seconds)) AS v(scope, id, seconds) WHERE v.id IS NOT NULL GROUP BY v.scope, v.id), "
                + "opened AS (SELECT scope, scope_id AS id, groups FROM workspace_dashboard_breakdown WHERE client_id = ? AND project_id = ?) "
                + "SELECT COALESCE(o.scope, w.scope), COALESCE(o.id, w.id), COALESCE(o.groups, 0), COALESCE(w.decided, 0), COALESCE(w.median, -1) "
                + "FROM opened o FULL JOIN waited w ON w.scope = o.scope AND w.id = o.id";
        return jdbc.query(sql, (rs, n) -> new Detail(rs.getString(1), rs.getObject(2, UUID.class), rs.getInt(3), rs.getLong(4), Math.round(rs.getDouble(5))),
                clientId, projectId, Timestamp.from(since), clientId, projectId);
    }

    // ------------------------------------------------------------------ trademark

    /**
     * The listings that got a new trademark risk in the period: {@code kind} and {@code version} name the change of the catalog or the watchlist, or are both null
     * for the total of the project. A listing is resolved when no mark of it is open; the median is of the time from the first news to the last answer, of the
     * listings answered by a clean result or an opened block (not of removed ones), -1 when there is none.
     */
    public record Risks(UUID projectId, String kind, String version, Instant firstAt, long listings, long resolved, long medianSeconds) {
    }

    public List<Risks> risks(UUID clientId, Collection<UUID> projectIds, Instant since) {
        return jdbc.query("WITH per AS (SELECT project_id, trigger_kind, trigger_version, listing_id, min(opened_at) AS opened, max(resolved_at) AS resolved, "
                + "bool_or(resolved_at IS NULL) AS open, bool_or(resolution = 'REMOVED') AS removed FROM workspace_dashboard_risk WHERE client_id = ? "
                + "AND project_id = ANY (?) AND opened_at >= ? GROUP BY project_id, trigger_kind, trigger_version, listing_id) "
                + "SELECT project_id, trigger_kind, trigger_version, min(opened), count(DISTINCT listing_id), count(DISTINCT listing_id) FILTER (WHERE NOT open), "
                + "percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM resolved - opened)) FILTER (WHERE NOT open AND NOT COALESCE(removed, FALSE)) "
                + "FROM per GROUP BY GROUPING SETS ((project_id, trigger_kind, trigger_version), (project_id)) ORDER BY min(opened) DESC", (rs, n) -> {
                    double median = rs.getDouble(7);
                    boolean none = rs.wasNull();
                    return new Risks(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), instant(rs.getObject(4, OffsetDateTime.class)), rs.getLong(5),
                            rs.getLong(6), none ? -1 : Math.round(median));
                }, clientId, array(projectIds), Timestamp.from(since));
    }

    // ------------------------------------------------------------------ templates

    /** What the newest template of an Amazon account states (ADR-071): its columns, and how many have a level from the file or a mark by hand. */
    public record Coverage(UUID accountId, UUID projectId, String accountName, UUID templateId, int columns, int known, boolean complete) {
    }

    public List<Coverage> coverage(UUID clientId, Collection<UUID> projectIds) {
        String sql = "SELECT a.id, a.project_id, a.name, t.id, s.column_count, "
                + "(SELECT count(*) FROM workspace_template_requirement q WHERE q.client_id = a.client_id AND q.template_id = t.id "
                + "AND (q.source = 'MANUAL' OR (q.file_level IS NOT NULL AND q.file_level <> 'UNKNOWN'))), "
                + "s.status = 'READ' AND s.unreadable_lists = '[]'::jsonb FROM workspace_account a "
                + "LEFT JOIN LATERAL (SELECT x.id FROM workspace_template x WHERE x.client_id = a.client_id AND x.account_id = a.id AND x.kind = 'AMAZON_BULK' "
                + "ORDER BY x.version DESC LIMIT 1) t ON TRUE LEFT JOIN workspace_template_requirement_set s ON s.client_id = a.client_id AND s.template_id = t.id "
                + "WHERE a.client_id = ? AND a.project_id = ANY (?) AND a.marketplace = 'AMAZON' AND a.enabled ORDER BY lower(a.name), a.id";
        return jdbc.query(sql, (rs, n) -> {
            int columns = rs.getInt(5);
            int known = rs.getInt(6);
            boolean read = rs.getBoolean(7);
            return new Coverage(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class), columns,
                    Math.min(known, columns), read && columns > 0 && known >= columns);
        }, clientId, array(projectIds));
    }
}
