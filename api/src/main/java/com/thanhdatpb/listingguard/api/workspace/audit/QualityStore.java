package com.thanhdatpb.listingguard.api.workspace.audit;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What "Chất lượng kiểm" reads (ADR-132): how the audited listings stand, what holds them back, how long the last check took and what people said about the findings.
 * Everything is read, nothing is stored. Discontinued and deleted listings are not counted, as in the work queue.
 */
@Component
@AuditEnabled
public class QualityStore {

    /** Whose listings are counted: every listing of the client, or those of the accounts of these projects. */
    public record Scope(UUID clientId, boolean everything, Set<UUID> projects) {

        private Object ids() {
            return projects.toArray(UUID[]::new);
        }
    }

    /**
     * @param p50 milliseconds of the check of one listing in the last run that timed any, null when no run did
     * @param wrong findings whose last answer is "Báo nhầm", of {@code answered}
     */
    public record Totals(long fix, long watch, long ok, long unchecked, Long p50, Long p95, long answered, long wrong) {

        /** The listings with a whole answer: what the shares are of. */
        public long judged() {
            return fix + watch + ok;
        }
    }

    /**
     * One cause that holds listings back: a mark, or a rule when the finding names none. {@code key} is {@code m:<mark>} or {@code r:<pack>:<rule>}.
     *
     * @param watched every finding of it comes from the watchlist
     * @param brandName one of them is a mark in the brand field that a project may allow: often the shop's own brand (ADR-131), so it is listed first
     * @param allowable one of them is of the catalog or of the lists of well-known names, which the list of ignored marks of a project silences
     * @param checked how many of the listings have a whole answer, the ones {@link Totals#judged} counts (ADR-144)
     * @param place where the cause stands in the most listings (ADR-144)
     */
    public record Cause(String key, String mark, String pack, String ruleId, boolean watched, boolean brandName, long listings, boolean allowable,
                        long checked, Place place) {
    }

    /** Where in a listing a finding stands, as "Chất lượng kiểm" names it (ADR-144); in the order that decides between two that are equally frequent. */
    public enum Place {
        TITLE_TAGS("f.field = 'title' OR f.field = 'tags' OR f.field LIKE 'tags[%'"),
        BODY("f.field = 'description' OR f.field = 'bullet_points' OR f.field LIKE 'bullet_points[%'"),
        PRINTED("f.field IN ('design_text', 'image_ocr')"),
        BRAND("f.field = 'brand'"),
        OTHER("");

        private final String condition;

        Place(String condition) {
            this.condition = condition;
        }

        private static String column() {
            StringBuilder cases = new StringBuilder("CASE");
            for (Place place : values()) {
                if (place != OTHER) {
                    cases.append(" WHEN ").append(place.condition).append(" THEN ").append(place.ordinal());
                }
            }
            return cases.append(" ELSE ").append(OTHER.ordinal()).append(" END").toString();
        }

        private static String counts() {
            StringBuilder counts = new StringBuilder();
            for (Place place : values()) {
                counts.append(", count(DISTINCT listing_id) FILTER (WHERE place = ").append(place.ordinal()).append(") AS place_").append(place.ordinal());
            }
            return counts.toString();
        }
    }

    /** A listing held back by one cause. {@code wrong}: somebody answered "Báo nhầm" to what holds it, in the check that is stored now. */
    public record Held(UUID listingId, String sku, String title, String account, boolean wrong, long total) {
    }

    /**
     * How many listings of one project one cause holds back, and the mark as its findings write it.
     *
     * @param watched every finding of it comes from the watchlist
     * @param allowable one of them is of the catalog or of the lists of well-known names, which the list of ignored marks of a project silences (ADR-067)
     * @param brandName one of those stands in the brand field
     */
    public record InProject(UUID projectId, long listings, String mark, boolean watched, boolean allowable, boolean brandName) {
    }

    /** A mark that a project keeps in its list of ignored marks (ADR-067). */
    public record Allowed(UUID projectId, String person, Instant at, String reason) {
    }

    /** A reason somebody wrote when they answered a finding. {@code mark} is null when the finding is not at its place any more. */
    public record Reason(Instant at, String person, UUID listingId, String sku, String mark, String ruleId, String verdict, String note) {
    }

    private final JdbcTemplate jdbc;

    public QualityStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String LISTINGS = """
             JOIN workspace_listing l ON l.id = f.listing_id AND l.client_id = f.client_id AND l.deleted_at IS NULL AND l.discontinued_at IS NULL
             JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id
             WHERE f.client_id = ? AND f.level IN ('error', 'high') AND (? OR a.project_id = ANY (?))""";

    private static final String TOTALS = """
            WITH scoped AS (
                SELECT l.id, l.content_hash, l.readings_hash FROM workspace_listing l
                JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id
                WHERE l.client_id = ? AND l.deleted_at IS NULL AND l.discontinued_at IS NULL AND (? OR a.project_id = ANY (?))),
            levels AS (
                SELECT CASE WHEN au.trademark_reason IS NULL OR au.trademark_reason IN ('UNAVAILABLE', 'INCOMPLETE')
                             OR au.content_hash IS DISTINCT FROM s.content_hash OR au.readings_hash IS DISTINCT FROM s.readings_hash THEN 'unchecked'
                        WHEN au.error_count > 0 THEN 'fix' WHEN au.warning_count > 0 THEN 'watch' ELSE 'ok' END AS level
                FROM scoped s JOIN workspace_listing_audit au ON au.listing_id = s.id AND au.client_id = ?),
            last_run AS (
                SELECT r.id FROM workspace_audit_run r JOIN workspace_account a ON a.id = r.account_id AND a.client_id = r.client_id
                WHERE r.client_id = ? AND r.status = 'DONE' AND r.done > 0 AND (? OR a.project_id = ANY (?))
                    AND EXISTS (SELECT 1 FROM workspace_listing_audit t WHERE t.client_id = r.client_id AND t.run_id = r.id AND t.check_millis IS NOT NULL)
                ORDER BY (r.listing_ids IS NULL) DESC, r.finished_at DESC, r.id LIMIT 1),
            times AS (
                SELECT round((percentile_cont(0.5) WITHIN GROUP (ORDER BY au.check_millis))::numeric)::bigint AS p50,
                    round((percentile_cont(0.95) WITHIN GROUP (ORDER BY au.check_millis))::numeric)::bigint AS p95
                FROM workspace_listing_audit au WHERE au.client_id = ? AND au.run_id = (SELECT id FROM last_run) AND au.check_millis IS NOT NULL),
            said AS (
                SELECT DISTINCT ON (v.listing_id, v.pack_id, v.rule_id, COALESCE(v.fingerprint, v.input_hash || ':' || v.finding_position)) v.verdict
                FROM workspace_finding_verdict v JOIN scoped s ON s.id = v.listing_id WHERE v.client_id = ?
                ORDER BY v.listing_id, v.pack_id, v.rule_id, COALESCE(v.fingerprint, v.input_hash || ':' || v.finding_position), v.updated_at DESC, v.id DESC)
            SELECT count(*) FILTER (WHERE level = 'fix') AS fix, count(*) FILTER (WHERE level = 'watch') AS watch, count(*) FILTER (WHERE level = 'ok') AS ok,
                count(*) FILTER (WHERE level = 'unchecked') AS unchecked, (SELECT p50 FROM times) AS p50, (SELECT p95 FROM times) AS p95,
                (SELECT count(*) FROM said) AS answered, (SELECT count(*) FROM said WHERE verdict = 'FALSE_POSITIVE') AS wrong
            FROM levels""";

    public Totals totals(Scope scope) {
        UUID client = scope.clientId();
        return jdbc.queryForObject(TOTALS, (rs, n) -> new Totals(rs.getLong("fix"), rs.getLong("watch"), rs.getLong("ok"), rs.getLong("unchecked"),
                millis(rs, "p50"), millis(rs, "p95"), rs.getLong("answered"), rs.getLong("wrong")),
                client, scope.everything(), scope.ids(), client, client, scope.everything(), scope.ids(), client, client);
    }

    /**
     * How the listings of one project stand for each part of the check (ADR-137): the trademark check apart from the missing fields and the rules, which is every
     * other pack. Only listings with a whole answer, as {@link Totals#judged}: {@code judged} of them, and how many each part holds at "Cần sửa ngay" and at
     * "Nên xem". The same listing may be held by both.
     */
    public record Parts(UUID projectId, long judged, long trademarkFix, long trademarkWatch, long rulesFix, long rulesWatch) {
    }

    private static final String PARTS = """
            WITH scoped AS (
                SELECT l.id, a.project_id, l.content_hash, l.readings_hash FROM workspace_listing l
                JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id
                WHERE l.client_id = ? AND l.deleted_at IS NULL AND l.discontinued_at IS NULL AND (? OR a.project_id = ANY (?))),
            whole AS (
                SELECT s.id, s.project_id FROM scoped s JOIN workspace_listing_audit au ON au.listing_id = s.id AND au.client_id = ?
                WHERE au.trademark_reason IS NOT NULL AND au.trademark_reason NOT IN ('UNAVAILABLE', 'INCOMPLETE')
                    AND au.content_hash IS NOT DISTINCT FROM s.content_hash AND au.readings_hash IS NOT DISTINCT FROM s.readings_hash),
            found AS (
                SELECT f.listing_id,
                    bool_or(f.pack = 'trademark-risk' AND f.level IN ('error', 'high')) AS trademark_fix,
                    bool_or(f.pack = 'trademark-risk' AND f.level IN ('warning', 'medium')) AS trademark_watch,
                    bool_or(f.pack <> 'trademark-risk' AND f.level IN ('error', 'high')) AS rules_fix,
                    bool_or(f.pack <> 'trademark-risk' AND f.level IN ('warning', 'medium')) AS rules_watch
                FROM workspace_listing_finding f JOIN whole w ON w.id = f.listing_id WHERE f.client_id = ? GROUP BY f.listing_id)
            SELECT w.project_id, count(*) AS judged,
                count(*) FILTER (WHERE n.trademark_fix) AS trademark_fix,
                count(*) FILTER (WHERE n.trademark_watch AND NOT n.trademark_fix) AS trademark_watch,
                count(*) FILTER (WHERE n.rules_fix) AS rules_fix,
                count(*) FILTER (WHERE n.rules_watch AND NOT n.rules_fix) AS rules_watch
            FROM whole w LEFT JOIN found n ON n.listing_id = w.id
            GROUP BY w.project_id""";

    public List<Parts> parts(Scope scope) {
        UUID client = scope.clientId();
        return jdbc.query(PARTS, (rs, n) -> new Parts(rs.getObject("project_id", UUID.class), rs.getLong("judged"), rs.getLong("trademark_fix"),
                rs.getLong("trademark_watch"), rs.getLong("rules_fix"), rs.getLong("rules_watch")), client, scope.everything(), scope.ids(), client, client);
    }

    /** A finding of the brand field that the list of ignored marks of a project silences. */
    private static final String BRAND_NAME = "bool_or(field = 'brand' AND (source = 'CATALOG' OR rule_id = 'famous_name'))";

    /** A listing with a whole answer, as {@link #TOTALS} counts one. */
    private static final String CHECKED = """
             EXISTS (SELECT 1 FROM workspace_listing_audit au WHERE au.listing_id = l.id AND au.client_id = l.client_id
                    AND au.trademark_reason IS NOT NULL AND au.trademark_reason NOT IN ('UNAVAILABLE', 'INCOMPLETE')
                    AND au.content_hash IS NOT DISTINCT FROM l.content_hash AND au.readings_hash IS NOT DISTINCT FROM l.readings_hash)""";

    private static final String CAUSES = """
            SELECT cause, min(mark) AS mark, min(pack) AS pack, min(rule_id) AS rule_id, bool_and(source = 'WATCHLIST') AS watched,
                """ + BRAND_NAME + """
             AS brand_name, count(DISTINCT listing_id) AS listings, bool_or(source = 'CATALOG' OR rule_id = 'famous_name') AS allowable,
                count(DISTINCT listing_id) FILTER (WHERE checked) AS checked""" + Place.counts() + """

            FROM (SELECT f.listing_id, f.mark, f.pack, f.rule_id, f.source, f.field,
                    CASE WHEN btrim(coalesce(f.mark, '')) <> '' THEN 'm:' || lower(btrim(f.mark)) ELSE 'r:' || f.pack || ':' || f.rule_id END AS cause,
                    """ + Place.column() + " AS place," + CHECKED + """
             AS checked
                FROM workspace_listing_finding f
            """ + LISTINGS + """
            ) held
            GROUP BY cause ORDER BY brand_name DESC, listings DESC, cause LIMIT ?""";

    /** The causes that hold back the most listings: a shop's own brand may be among them, so those of the brand field first. */
    public List<Cause> causes(Scope scope, int limit) {
        return jdbc.query(CAUSES, (rs, n) -> new Cause(rs.getString("cause"), rs.getString("mark"), rs.getString("pack"), rs.getString("rule_id"),
                rs.getBoolean("watched"), rs.getBoolean("brand_name"), rs.getLong("listings"), rs.getBoolean("allowable"), rs.getLong("checked"),
                mostOften(rs)), scope.clientId(), scope.everything(), scope.ids(), limit);
    }

    private static Place mostOften(ResultSet rs) throws SQLException {
        Place most = Place.TITLE_TAGS;
        for (Place place : Place.values()) {
            if (rs.getLong("place_" + place.ordinal()) > rs.getLong("place_" + most.ordinal())) {
                most = place;
            }
        }
        return most;
    }

    /** The findings of one cause: a mark, or the pack and the rule of one without a mark. */
    private static String of(String mark) {
        return mark != null ? " AND lower(btrim(f.mark)) = ?" : " AND btrim(coalesce(f.mark, '')) = '' AND f.pack = ? AND f.rule_id = ?";
    }

    private static List<Object> arguments(Scope scope, String mark, String pack, String rule) {
        List<Object> arguments = new ArrayList<>(List.of(scope.clientId(), scope.everything(), scope.ids()));
        if (mark != null) {
            arguments.add(mark);
        } else {
            arguments.add(pack);
            arguments.add(rule);
        }
        return arguments;
    }

    /** A "Báo nhầm" at the place of this finding, given on the very check that is stored (as {@link #REASONS} matches one). */
    private static final String ANSWERED_WRONG = """
             EXISTS (SELECT 1 FROM workspace_finding_verdict v JOIN workspace_listing_audit au ON au.listing_id = v.listing_id AND au.client_id = v.client_id
                    AND au.input_hash = v.input_hash AND au.analysis_version = v.analysis_version
                WHERE v.client_id = f.client_id AND v.listing_id = f.listing_id AND v.pack_id = f.pack AND v.rule_id = f.rule_id AND v.finding_position = f.position
                    AND v.verdict = 'FALSE_POSITIVE')""";

    /** The first listings a cause holds back, by SKU; each row says how many there are in all. */
    public List<Held> held(Scope scope, String mark, String pack, String rule, int limit) {
        String sql = "SELECT id, sku, title, account, bool_or(wrong) AS wrong, count(*) OVER () AS total FROM (SELECT l.id, l.sku, l.title, a.name AS account, "
                + ANSWERED_WRONG + " AS wrong FROM workspace_listing_finding f " + LISTINGS + of(mark)
                + ") x GROUP BY id, sku, title, account ORDER BY sku, id LIMIT ?";
        List<Object> arguments = arguments(scope, mark, pack, rule);
        arguments.add(limit);
        return jdbc.query(sql, (rs, n) -> new Held(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("title"), rs.getString("account"),
                rs.getBoolean("wrong"), rs.getLong("total")), arguments.toArray());
    }

    /** Where in the stored check of one listing the findings of a cause stand; empty when the listing is not one of the scope or the cause does not hold it. */
    public List<Integer> positions(Scope scope, String mark, String pack, String rule, UUID listingId) {
        String sql = "SELECT f.position FROM workspace_listing_finding f " + LISTINGS + of(mark) + " AND l.id = ? ORDER BY f.position";
        List<Object> arguments = arguments(scope, mark, pack, rule);
        arguments.add(listingId);
        return jdbc.queryForList(sql, Integer.class, arguments.toArray());
    }

    /** The projects a cause stands in, the one with the most listings first. */
    public List<InProject> byProject(Scope scope, String mark, String pack, String rule) {
        String sql = "SELECT a.project_id, count(DISTINCT f.listing_id) AS listings, min(f.mark) AS mark, bool_and(f.source = 'WATCHLIST') AS watched, "
                + "bool_or(f.source = 'CATALOG' OR f.rule_id = 'famous_name') AS allowable, "
                + "bool_or(f.field = 'brand' AND (f.source = 'CATALOG' OR f.rule_id = 'famous_name')) AS brand_name "
                + "FROM workspace_listing_finding f " + LISTINGS + of(mark) + " GROUP BY a.project_id ORDER BY listings DESC, a.project_id";
        return jdbc.query(sql, (rs, n) -> new InProject(rs.getObject("project_id", UUID.class), rs.getLong("listings"), rs.getString("mark"),
                rs.getBoolean("watched"), rs.getBoolean("allowable"), rs.getBoolean("brand_name")), arguments(scope, mark, pack, rule).toArray());
    }

    /** The projects of these that keep the mark in their list of ignored marks, by its normalized form. */
    public List<Allowed> allowed(UUID clientId, Set<UUID> projects, String markNorm) {
        return jdbc.query("""
                SELECT w.project_id, w.reason, w.created_at, COALESCE(NULLIF(btrim(p.display_name), ''), p.email) AS person
                FROM workspace_rule_allow w LEFT JOIN account p ON p.id = w.created_by AND p.client_id = w.client_id
                WHERE w.client_id = ? AND w.project_id = ANY (?) AND w.mark_norm = ? AND w.removed_at IS NULL""",
                (rs, n) -> new Allowed(rs.getObject("project_id", UUID.class), rs.getString("person"), instant(rs, "created_at"), rs.getString("reason")),
                clientId, projects.toArray(UUID[]::new), markNorm);
    }

    private static final String REASONS = """
            SELECT v.note, v.verdict, v.updated_at, v.rule_id, COALESCE(NULLIF(btrim(p.display_name), ''), p.email) AS person, l.id AS listing_id, l.sku, f.mark
            FROM workspace_finding_verdict v
            JOIN workspace_listing l ON l.id = v.listing_id AND l.client_id = v.client_id AND l.deleted_at IS NULL
            JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id
            JOIN account p ON p.id = v.account_id AND p.client_id = v.client_id
            LEFT JOIN workspace_listing_audit au ON au.listing_id = v.listing_id AND au.client_id = v.client_id AND au.input_hash = v.input_hash
                AND au.analysis_version = v.analysis_version
            LEFT JOIN workspace_listing_finding f ON au.listing_id IS NOT NULL AND f.listing_id = v.listing_id AND f.client_id = v.client_id
                AND f.position = v.finding_position AND f.pack = v.pack_id AND f.rule_id = v.rule_id
            WHERE v.client_id = ? AND v.note IS NOT NULL AND (? OR a.project_id = ANY (?))
            ORDER BY v.updated_at DESC, v.id DESC LIMIT ?""";

    /** The newest reasons people wrote. The mark is named only for a reason given on the check that is stored now, so it is never a guess. */
    public List<Reason> reasons(Scope scope, int limit) {
        return jdbc.query(REASONS, (rs, n) -> new Reason(instant(rs, "updated_at"), rs.getString("person"), rs.getObject("listing_id", UUID.class),
                rs.getString("sku"), rs.getString("mark"), rs.getString("rule_id"), rs.getString("verdict"), rs.getString("note")),
                scope.clientId(), scope.everything(), scope.ids(), limit);
    }

    private static Long millis(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime time = rs.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }
}
