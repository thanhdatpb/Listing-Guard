package com.thanhdatpb.listingguard.api.app.trademark;

import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Status;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.SubjectKind;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Urgency;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlertsEnabled;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * The statements of the Trademark screen (ADR-086). Each starts from {@code client_id = ?}; the whole screen is four statements whatever the number of marks:
 * the alerts, the catalog entries behind them, the served catalog date and the counts of visible live listings and drafts.
 */
@Repository
@ProjectAlertsEnabled
public class TrademarkStore {

    /** How far back a closed alert is shown in "Đã xử lý" and "Báo nhầm". */
    static final int CLOSED_DAYS = 30;
    /** More alerts than this are not read: the screen says there are more. */
    static final int MAX_ALERTS = 5_000;

    /**
     * The i18n message keys of the public API's trademark risk reasons ({@code trademark.reason.*}). The scorer builds them
     * as {@code "trademark.reason." + weightKey} and they are resolved through Spring's MessageSource; they are enumerated
     * here so every key of {@code messages.properties} stays in use (see ConsoleTextInTemplatesTest) and stays in sync
     * with the scorer.
     */
    static final Set<String> TRADEMARK_REASON_MESSAGE_KEYS = Set.of(
            "trademark.reason.serial_count_crowded",
            "trademark.reason.owner_count_crowded",
            "trademark.reason.dictionary_word",
            "trademark.reason.high_frequency_zipf",
            "trademark.reason.disclaimed_word",
            "trademark.reason.supplemental_register",
            "trademark.reason.design_or_other_mark",
            "trademark.reason.owner_portfolio_large",
            "trademark.reason.famous_entity_match",
            "trademark.reason.field_brand_or_shop",
            "trademark.reason.title_start",
            "trademark.reason.all_caps_use",
            "trademark.reason.multi_word_phrase",
            "trademark.reason.next_to_product_word",
            "trademark.reason.inspired_pattern",
            "trademark.reason.nice_class_overlap",
            "trademark.reason.nice_class_mismatch",
            "trademark.reason.status_registered",
            "trademark.reason.status_pending",
            "trademark.reason.watchlist_match");

    /**
     * One alert with what the reader needs of its listing, as they are now. {@code rootId} is the parent of the set, or the listing itself;
     * {@code watchlistSerial} is the USPTO serial number the watchlist entry has now, or null.
     */
    public record Line(UUID id, UUID listingId, UUID rootId, UUID projectId, String projectName, SubjectKind kind, String subject, String markLabel,
                       UUID watchlistEntry, String watchlistSerial, String field, Level level, Urgency urgency, Status status, LocalDate markStatusDate,
                       String catalogVersion, Instant openedAt, Instant resolvedAt, String note, String sku, String title, String listingStatus, UUID ownerId,
                       boolean asked) {
    }

    /** What the catalog says of a mark in one version. */
    public record Entry(String version, String normalized, String display, List<Integer> classes, String sourceId) {
    }

    private final JdbcTemplate jdbc;

    public TrademarkStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        OffsetDateTime time = rs.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    /** The alerts of these projects that are open, or were closed in the last {@link #CLOSED_DAYS} days, newest first. */
    public List<Line> alerts(UUID clientId, Collection<UUID> projects, Instant now) {
        if (projects.isEmpty()) {
            return List.of();
        }
        String sql = "SELECT w.id, w.listing_id, a.project_id, p.name AS project_name, w.subject_kind, w.subject, w.mark_label, w.watchlist_entry_id, w.field, "
                + "w.level, w.urgency, w.status, w.mark_status_date, w.catalog_version, w.opened_at, w.resolved_at, w.resolution_note, l.sku, l.title, "
                + "l.status AS listing_status, l.owner_account_id, COALESCE((SELECT r.id FROM workspace_listing r WHERE r.client_id = l.client_id "
                + "AND r.account_id = l.account_id AND r.sku = l.parent_sku AND r.deleted_at IS NULL LIMIT 1), l.id) AS root_id, "
                + "EXISTS (SELECT 1 FROM workspace_alert_dismissal d WHERE d.alert_id = w.id AND d.client_id = w.client_id AND d.confirmed_at IS NULL "
                + "AND d.rejected_at IS NULL) AS asked, COALESCE((SELECT e.serial_number FROM workspace_project_watchlist_entry e WHERE e.id = w.watchlist_entry_id "
                + "AND e.client_id = w.client_id), (SELECT e.serial_number FROM trademark_watchlist_entry e WHERE e.id = w.watchlist_entry_id "
                + "AND e.client_id = w.client_id)) AS watchlist_serial FROM workspace_alert w "
                + "JOIN workspace_listing l ON l.id = w.listing_id AND l.client_id = w.client_id AND l.deleted_at IS NULL "
                + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "JOIN workspace_project p ON p.id = a.project_id AND p.client_id = a.client_id "
                + "WHERE w.client_id = ? AND a.project_id = ANY (?) AND (w.status IN ('NEW', 'IN_PROGRESS') OR w.updated_at >= ?) "
                + "ORDER BY w.opened_at DESC, w.id LIMIT " + MAX_ALERTS;
        return jdbc.query(sql, (PreparedStatementSetter) ps -> {
            ps.setObject(1, clientId);
            ps.setArray(2, ps.getConnection().createArrayOf("uuid", projects.toArray()));
            ps.setTimestamp(3, Timestamp.from(now.minus(java.time.Duration.ofDays(CLOSED_DAYS))));
        }, (RowMapper<Line>) (rs, n) -> {
            Date day = rs.getDate("mark_status_date");
            return new Line(rs.getObject("id", UUID.class), rs.getObject("listing_id", UUID.class), rs.getObject("root_id", UUID.class),
                    rs.getObject("project_id", UUID.class), rs.getString("project_name"), SubjectKind.valueOf(rs.getString("subject_kind")),
                    rs.getString("subject"), rs.getString("mark_label"), rs.getObject("watchlist_entry_id", UUID.class),
                    rs.getString("watchlist_serial"), rs.getString("field"),
                    Level.of(rs.getString("level")).orElseThrow(), Urgency.valueOf(rs.getString("urgency")), Status.valueOf(rs.getString("status")),
                    day == null ? null : day.toLocalDate(), rs.getString("catalog_version"), instant(rs, "opened_at"), instant(rs, "resolved_at"),
                    rs.getString("resolution_note"), rs.getString("sku"), rs.getString("title"), rs.getString("listing_status"),
                    rs.getObject("owner_account_id", UUID.class), rs.getBoolean("asked"));
        });
    }

    /**
     * The entries of these marks, in the versions the alerts were made from. An entry merged from several records keeps the id of every one of them (V16):
     * {@code sourceId} is the first that is a USPTO serial number, or null.
     */
    public List<Entry> entries(Collection<String> versions, Collection<String> marks) {
        if (versions.isEmpty() || marks.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT v.version, e.normalized, e.display, e.nice_classes, (SELECT s.id FROM unnest(e.source_ids) WITH ORDINALITY s(id, n) "
                + "WHERE s.id ~ '^uspto:[0-9]{8}$' ORDER BY s.n LIMIT 1) AS source_id FROM trademark_catalog_version v "
                + "JOIN trademark_entry e ON e.catalog_version_id = v.id WHERE v.version = ANY (?) AND e.normalized = ANY (?)",
                (PreparedStatementSetter) ps -> {
                    ps.setArray(1, ps.getConnection().createArrayOf("text", versions.toArray()));
                    ps.setArray(2, ps.getConnection().createArrayOf("text", marks.toArray()));
                }, (RowMapper<Entry>) (rs, n) -> {
                    List<Integer> classes = new ArrayList<>();
                    for (Object value : (Object[]) rs.getArray("nice_classes").getArray()) {
                        classes.add(((Number) value).intValue());
                    }
                    return new Entry(rs.getString("version"), rs.getString("normalized"), rs.getString("display"), classes, rs.getString("source_id"));
                });
    }

    public LocalDate servedDate(Long id) {
        return id == null ? null : jdbc.query("SELECT source_date FROM trademark_catalog_version WHERE id = ?",
                (rs, n) -> rs.getObject(1, LocalDate.class), id).stream().findFirst().orElse(null);
    }

    public record Counts(long live, long drafts) {}

    public Counts counts(UUID clientId, Collection<UUID> projects, Collection<UUID> own, UUID account) {
        return jdbc.query("""
                SELECT count(*) FILTER (WHERE l.status = 'LIVE'),
                       count(*) FILTER (WHERE l.status IN ('DRAFT','CHANGES_REQUESTED'))
                FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id
                WHERE l.client_id = ? AND a.project_id = ANY (?) AND l.deleted_at IS NULL AND l.parent_sku IS NULL
                  AND (NOT (a.project_id = ANY (?)) OR l.owner_account_id = ?)
                """, (PreparedStatementSetter) ps -> {
                    ps.setObject(1, clientId);
                    ps.setArray(2, ps.getConnection().createArrayOf("uuid", projects.toArray()));
                    ps.setArray(3, ps.getConnection().createArrayOf("uuid", own.toArray()));
                    ps.setObject(4, account);
                }, (rs, n) -> new Counts(rs.getLong(1), rs.getLong(2))).getFirst();
    }

    /**
     * How many marks need fixing now for a reader: the marks of open "Cần sửa ngay" alerts, in the projects they lead (all of them) and in the projects where
     * they sell (their own listings). For the number on the menu.
     */
    public int nowMarks(UUID clientId, Collection<UUID> leading, Collection<UUID> selling, UUID accountId) {
        if (leading.isEmpty() && selling.isEmpty()) {
            return 0;
        }
        return jdbc.query("SELECT COUNT(*) FROM (SELECT DISTINCT a.project_id, w.subject_kind, w.subject FROM workspace_alert w "
                + "JOIN workspace_listing l ON l.id = w.listing_id AND l.client_id = w.client_id AND l.deleted_at IS NULL "
                + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id WHERE w.client_id = ? AND w.status IN ('NEW', 'IN_PROGRESS') "
                + "AND w.urgency = 'FIX_NOW' AND w.level IN ('error', 'high') AND (a.project_id = ANY (?) OR (a.project_id = ANY (?) AND l.owner_account_id = ?))) m",
                (PreparedStatementSetter) ps -> {
                    ps.setObject(1, clientId);
                    ps.setArray(2, ps.getConnection().createArrayOf("uuid", leading.toArray()));
                    ps.setArray(3, ps.getConnection().createArrayOf("uuid", selling.toArray()));
                    ps.setObject(4, accountId);
                }, (rs, n) -> rs.getInt(1)).stream().findFirst().orElse(0);
    }

    /** Catalog entries by version and normalized mark, for a quick lookup. */
    public static Map<String, Entry> byKey(List<Entry> entries) {
        Map<String, Entry> map = new HashMap<>();
        entries.forEach(entry -> map.put(entry.version() + "|" + entry.normalized(), entry));
        return map;
    }
}
