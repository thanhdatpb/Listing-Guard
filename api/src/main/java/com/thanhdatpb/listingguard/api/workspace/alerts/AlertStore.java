package com.thanhdatpb.listingguard.api.workspace.alerts;

import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Alert;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Delivery;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.DeliveryKind;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Dismissal;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Group;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.OpenAlert;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Status;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.SubjectKind;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Urgency;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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

/**
 * Every statement of the alerts by project (ADR-077, V72). Each one that reads or writes a client's data starts from {@code client_id = ?}. What a send
 * reads is one statement for each kind of thing, whatever the number of projects or people (§7).
 */
@Repository
@ProjectAlertsEnabled
public class AlertStore {

    private static final String ALERT_COLUMNS = "w.id, w.client_id, w.project_id, w.listing_id, w.subject_kind, w.subject, w.mark_norm, w.watchlist_entry_id, "
            + "w.mark_label, w.phrase, w.phrase_norm, w.field, w.span_start, w.span_end, w.level, w.urgency, w.mark_status, w.mark_status_date, w.status, "
            + "w.group_id, w.input_hash, w.catalog_version, w.opened_at, w.updated_at, w.resolved_at, w.resolved_by, w.resolution_note";

    private static final RowMapper<Alert> ALERT = (rs, n) -> alert(rs);

    private final JdbcTemplate jdbc;

    public AlertStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Alert alert(ResultSet rs) throws SQLException {
        Date markDate = rs.getDate("mark_status_date");
        return new Alert(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getObject("listing_id", UUID.class), SubjectKind.valueOf(rs.getString("subject_kind")), rs.getString("subject"),
                rs.getString("mark_norm"), rs.getObject("watchlist_entry_id", UUID.class), rs.getString("mark_label"), rs.getString("phrase"),
                rs.getString("phrase_norm"), rs.getString("field"), (Integer) rs.getObject("span_start"), (Integer) rs.getObject("span_end"),
                level(rs.getString("level")), Urgency.valueOf(rs.getString("urgency")), rs.getString("mark_status"),
                markDate == null ? null : markDate.toLocalDate(), Status.valueOf(rs.getString("status")), rs.getObject("group_id", UUID.class),
                rs.getString("input_hash"), rs.getString("catalog_version"), instant(rs, "opened_at"), instant(rs, "updated_at"),
                instant(rs, "resolved_at"), rs.getObject("resolved_by", UUID.class), rs.getString("resolution_note"));
    }

    private static Level level(String code) {
        return Level.of(code).orElseThrow();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime time = rs.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Date date(LocalDate day) {
        return day == null ? null : Date.valueOf(day);
    }

    private static void uuids(PreparedStatement statement, int index, Collection<UUID> ids) throws SQLException {
        statement.setArray(index, statement.getConnection().createArrayOf("uuid", ids.toArray()));
    }

    /** One writer of a client's alerts at a time, until the transaction ends. */
    public void lock(UUID clientId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {
        }, "workspace-alert:" + clientId);
    }

    // ------------------------------------------------------------------ what a sync reads

    /** A listing that carries a trademark finding or an alert, with its latest audit. {@code findings} counts every finding the audit kept. */
    public record Subject(UUID listingId, UUID accountId, UUID projectId, boolean deleted, Instant updatedAt, String inputHash, boolean trademarkRan,
                          boolean watchlistRan, String catalogVersion, int findings, String fields) {
    }

    /** @param accountId one seller account, or null; @param listingIds only these listings, or null */
    public Map<UUID, Subject> subjects(UUID clientId, UUID accountId, Collection<UUID> listingIds) {
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        StringBuilder where = new StringBuilder("l.client_id = ?");
        if (accountId != null) {
            where.append(" AND l.account_id = ?");
            args.add(accountId);
        }
        if (listingIds != null) {
            where.append(" AND l.id = ANY (?)");
            args.add(listingIds.toArray(UUID[]::new));
        }
        String sql = "SELECT l.id, l.account_id, a.project_id, l.deleted_at IS NOT NULL AS deleted, l.updated_at, au.input_hash, au.trademark_ran, "
                + "au.trademark_reason, au.catalog_version, (SELECT COUNT(*) FROM workspace_listing_finding c WHERE c.client_id = l.client_id "
                + "AND c.listing_id = l.id) AS findings, l.fields::text AS fields FROM workspace_listing l "
                + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "LEFT JOIN workspace_listing_audit au ON au.listing_id = l.id AND au.client_id = l.client_id WHERE " + where
                + " AND a.project_id IS NOT NULL AND (EXISTS (SELECT 1 FROM workspace_listing_finding f WHERE f.client_id = l.client_id AND f.listing_id = l.id "
                + "AND f.source IN ('CATALOG', 'WATCHLIST')) OR EXISTS (SELECT 1 FROM workspace_alert w WHERE w.client_id = l.client_id AND w.listing_id = l.id))";
        Map<UUID, Subject> found = new LinkedHashMap<>();
        jdbc.query(sql, (PreparedStatementSetter) ps -> {
            for (int i = 0; i < args.size(); i++) {
                if (args.get(i) instanceof UUID[] ids) {
                    ps.setArray(i + 1, ps.getConnection().createArrayOf("uuid", ids));
                } else {
                    ps.setObject(i + 1, args.get(i));
                }
            }
        }, (RowCallbackHandler) rs -> {
            String reason = rs.getString("trademark_reason");
            boolean ran = rs.getBoolean("trademark_ran");
            found.put(rs.getObject("id", UUID.class), new Subject(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class),
                    rs.getObject("project_id", UUID.class), rs.getBoolean("deleted"), instant(rs, "updated_at"),
                    rs.getString("input_hash") == null ? null : rs.getString("input_hash").strip(), ran, ran || "WATCHLIST_ONLY".equals(reason),
                    rs.getString("catalog_version"), rs.getInt("findings"), rs.getString("fields")));
        });
        return found;
    }

    /** A trademark finding of a listing's latest audit. */
    public record Found(UUID listingId, Level level, Source source, String field, Integer spanStart, Integer spanEnd, String mark, String serial,
                        String catalogVersion, UUID watchlistEntry, boolean isNew) {
    }

    public List<Found> findings(UUID clientId, Collection<UUID> listingIds) {
        return jdbc.query("SELECT listing_id, level, source, field, span_start, span_end, mark, serial, catalog_version, watchlist_entry, is_new "
                + "FROM workspace_listing_finding WHERE client_id = ? AND listing_id = ANY (?) AND source IN ('CATALOG', 'WATCHLIST') "
                + "ORDER BY listing_id, position", (PreparedStatementSetter) ps -> {
            ps.setObject(1, clientId);
            uuids(ps, 2, listingIds);
        }, (RowMapper<Found>) (rs, n) -> new Found(rs.getObject("listing_id", UUID.class), level(rs.getString("level")),
                Source.valueOf(rs.getString("source")), rs.getString("field"), (Integer) rs.getObject("span_start"), (Integer) rs.getObject("span_end"),
                rs.getString("mark"), rs.getString("serial"), rs.getString("catalog_version"), rs.getObject("watchlist_entry", UUID.class),
                rs.getBoolean("is_new")));
    }

    public List<Alert> alertsOf(UUID clientId, Collection<UUID> listingIds) {
        return jdbc.query("SELECT " + ALERT_COLUMNS + " FROM workspace_alert w WHERE w.client_id = ? AND w.listing_id = ANY (?)",
                (PreparedStatementSetter) ps -> {
                    ps.setObject(1, clientId);
                    uuids(ps, 2, listingIds);
                }, ALERT);
    }

    public Optional<Alert> alert(UUID clientId, UUID alertId) {
        return jdbc.query("SELECT " + ALERT_COLUMNS + " FROM workspace_alert w WHERE w.client_id = ? AND w.id = ?", ALERT, clientId, alertId)
                .stream().findFirst();
    }

    /** The last person who changed each of these listings; a listing changed by nobody (a job) is absent. */
    public Map<UUID, UUID> lastEditors(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, UUID> editors = new HashMap<>();
        jdbc.query("SELECT DISTINCT ON (listing_id) listing_id, changed_by FROM workspace_listing_history WHERE client_id = ? AND listing_id = ANY (?) "
                + "AND change_kind <> 'OWNER' ORDER BY listing_id, id DESC", (PreparedStatementSetter) ps -> {
            ps.setObject(1, clientId);
            uuids(ps, 2, listingIds);
        }, (RowCallbackHandler) rs -> {
            UUID by = rs.getObject("changed_by", UUID.class);
            if (by != null) {
                editors.put(rs.getObject("listing_id", UUID.class), by);
            }
        });
        return editors;
    }

    /** The confirmed false positives of the client: what must not be told again. */
    public List<Dismissal> confirmedDismissals(UUID clientId) {
        return jdbc.query("SELECT * FROM workspace_alert_dismissal WHERE client_id = ? AND confirmed_at IS NOT NULL", DISMISSAL, clientId);
    }

    /** A catalog version of a seller account's finished runs, newest first. */
    public record RunCatalog(UUID accountId, String catalogVersion, Instant queuedAt) {
    }

    public List<RunCatalog> runCatalogs(UUID clientId, Collection<UUID> accountIds) {
        return jdbc.query("SELECT account_id, catalog_version, created_at FROM workspace_audit_run WHERE client_id = ? AND account_id = ANY (?) "
                + "AND status = 'DONE' AND catalog_version IS NOT NULL ORDER BY account_id, created_at DESC", (PreparedStatementSetter) ps -> {
            ps.setObject(1, clientId);
            uuids(ps, 2, accountIds);
        }, (RowMapper<RunCatalog>) (rs, n) -> new RunCatalog(rs.getObject("account_id", UUID.class), rs.getString("catalog_version"),
                instant(rs, "created_at")));
    }

    /** What a catalog version holds of a mark in match form. */
    public record CatalogEntry(String catalogVersion, String markNorm, String status, List<String> sourceIds, LocalDate sourceDate) {
    }

    public List<CatalogEntry> catalogEntries(Collection<String> versions, Collection<String> marks) {
        if (versions.isEmpty() || marks.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT v.version, e.normalized, e.status, e.source_ids, v.source_date FROM trademark_catalog_version v "
                + "JOIN trademark_entry e ON e.catalog_version_id = v.id WHERE v.version = ANY (?) AND e.normalized = ANY (?)",
                (PreparedStatementSetter) ps -> {
                    ps.setArray(1, ps.getConnection().createArrayOf("text", versions.toArray()));
                    ps.setArray(2, ps.getConnection().createArrayOf("text", marks.toArray()));
                }, (RowMapper<CatalogEntry>) (rs, n) -> new CatalogEntry(rs.getString("version"), rs.getString("normalized"), rs.getString("status"),
                        List.of((String[]) rs.getArray("source_ids").getArray()), rs.getDate("source_date").toLocalDate()));
    }

    /**
     * The last status date the {@code tsdr-status} job recorded for each of these serial numbers (only read while pending marks are watched). An answer a
     * person asked for on one finding does not count: it changes no alert (ADR-113).
     */
    public Map<String, LocalDate> tsdrStatusDates(Collection<String> serials) {
        Map<String, LocalDate> dates = new HashMap<>();
        if (serials.isEmpty()) {
            return dates;
        }
        jdbc.query("SELECT DISTINCT ON (t.serial_number) t.serial_number, t.status_date FROM tsdr_status t JOIN tsdr_status_run r ON r.id = t.run_id "
                + "AND NOT r.requested WHERE t.serial_number = ANY (?) AND t.call_result = 'OK' ORDER BY t.serial_number, t.checked_at DESC",
                (PreparedStatementSetter) ps ->
                ps.setArray(1, ps.getConnection().createArrayOf("text", serials.toArray())), (RowCallbackHandler) rs -> {
            Date day = rs.getDate("status_date");
            if (day != null) {
                dates.put(rs.getString("serial_number"), day.toLocalDate());
            }
        });
        return dates;
    }

    // ------------------------------------------------------------------ what a sync writes

    public void insert(List<Alert> alerts) {
        jdbc.batchUpdate("INSERT INTO workspace_alert (id, client_id, project_id, listing_id, subject_kind, subject, mark_norm, watchlist_entry_id, mark_label, "
                + "phrase, phrase_norm, field, span_start, span_end, level, urgency, mark_status, mark_status_date, status, group_id, input_hash, catalog_version, "
                + "opened_at, updated_at, resolved_at, resolved_by, resolution_note) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                + "?, ?, ?, ?, ?) ON CONFLICT (client_id, listing_id, subject_kind, subject) DO NOTHING", alerts, 500, (ps, a) -> {
            ps.setObject(1, a.id());
            ps.setObject(2, a.clientId());
            ps.setObject(3, a.projectId());
            ps.setObject(4, a.listingId());
            ps.setString(5, a.subjectKind().name());
            ps.setString(6, a.subject());
            ps.setString(7, a.markNorm());
            ps.setObject(8, a.watchlistEntry());
            ps.setString(9, a.markLabel());
            ps.setString(10, a.phrase());
            ps.setString(11, a.phraseNorm());
            ps.setString(12, a.field());
            ps.setObject(13, a.spanStart());
            ps.setObject(14, a.spanEnd());
            ps.setString(15, a.level().code());
            ps.setString(16, a.urgency().name());
            ps.setString(17, a.markStatus());
            ps.setDate(18, date(a.markStatusDate()));
            ps.setString(19, a.status().name());
            ps.setObject(20, a.groupId());
            ps.setString(21, a.inputHash());
            ps.setString(22, a.catalogVersion());
            ps.setTimestamp(23, ts(a.openedAt()));
            ps.setTimestamp(24, ts(a.updatedAt()));
            ps.setTimestamp(25, ts(a.resolvedAt()));
            ps.setObject(26, a.resolvedBy());
            ps.setString(27, a.resolutionNote());
        });
    }

    public void update(List<Alert> alerts) {
        jdbc.batchUpdate("UPDATE workspace_alert SET project_id = ?, mark_label = ?, phrase = ?, phrase_norm = ?, field = ?, span_start = ?, span_end = ?, "
                + "level = ?, urgency = ?, mark_status = ?, mark_status_date = ?, status = ?, group_id = ?, input_hash = ?, catalog_version = ?, opened_at = ?, "
                + "updated_at = ?, resolved_at = ?, resolved_by = ?, resolution_note = ? WHERE id = ? AND client_id = ?", alerts, 500, (ps, a) -> {
            ps.setObject(1, a.projectId());
            ps.setString(2, a.markLabel());
            ps.setString(3, a.phrase());
            ps.setString(4, a.phraseNorm());
            ps.setString(5, a.field());
            ps.setObject(6, a.spanStart());
            ps.setObject(7, a.spanEnd());
            ps.setString(8, a.level().code());
            ps.setString(9, a.urgency().name());
            ps.setString(10, a.markStatus());
            ps.setDate(11, date(a.markStatusDate()));
            ps.setString(12, a.status().name());
            ps.setObject(13, a.groupId());
            ps.setString(14, a.inputHash());
            ps.setString(15, a.catalogVersion());
            ps.setTimestamp(16, ts(a.openedAt()));
            ps.setTimestamp(17, ts(a.updatedAt()));
            ps.setTimestamp(18, ts(a.resolvedAt()));
            ps.setObject(19, a.resolvedBy());
            ps.setString(20, a.resolutionNote());
            ps.setObject(21, a.id());
            ps.setObject(22, a.clientId());
        });
    }

    /** "Seen": the new alerts of a listing are being worked on. */
    public int seen(UUID clientId, UUID listingId, Instant at) {
        return jdbc.update("UPDATE workspace_alert SET status = 'IN_PROGRESS', updated_at = ? WHERE client_id = ? AND listing_id = ? AND status = 'NEW'",
                ts(at), clientId, listingId);
    }

    // ------------------------------------------------------------------ groups

    /** The alerts opened since {@code since} that are still open, for the grouping. */
    public List<Alert> openSince(UUID clientId, Instant since) {
        return jdbc.query("SELECT " + ALERT_COLUMNS + " FROM workspace_alert w WHERE w.client_id = ? AND w.opened_at >= ? "
                + "AND w.status IN ('NEW', 'IN_PROGRESS')", ALERT, clientId, ts(since));
    }

    private static final RowMapper<Group> GROUP = (rs, n) -> new Group(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
            SubjectKind.valueOf(rs.getString("subject_kind")), rs.getString("subject"), rs.getString("mark_label"), rs.getDate("opened_on").toLocalDate(),
            rs.getInt("listing_count"), instant(rs, "opened_at"));

    public List<Group> groupsSince(UUID clientId, LocalDate since) {
        return jdbc.query("SELECT * FROM workspace_alert_group WHERE client_id = ? AND opened_on >= ?", GROUP, clientId, date(since));
    }

    /** The groups that still have an open alert. */
    public List<Group> openGroups(UUID clientId) {
        return jdbc.query("SELECT * FROM workspace_alert_group g WHERE g.client_id = ? AND EXISTS (SELECT 1 FROM workspace_alert w WHERE w.group_id = g.id "
                + "AND w.client_id = g.client_id AND w.status IN ('NEW', 'IN_PROGRESS')) ORDER BY g.opened_at, g.id", GROUP, clientId);
    }

    public void insertGroup(UUID clientId, Group g) {
        jdbc.update("INSERT INTO workspace_alert_group (id, client_id, project_id, subject_kind, subject, mark_label, opened_on, listing_count, opened_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", g.id(), clientId, g.projectId(), g.subjectKind().name(), g.subject(), g.markLabel(),
                date(g.openedOn()), g.listingCount(), ts(g.openedAt()));
    }

    public void attach(UUID clientId, UUID groupId, Collection<UUID> alertIds, int listingCount) {
        jdbc.update("UPDATE workspace_alert SET group_id = ? WHERE client_id = ? AND id = ANY (?)", (PreparedStatementSetter) ps -> {
            ps.setObject(1, groupId);
            ps.setObject(2, clientId);
            uuids(ps, 3, alertIds);
        });
        jdbc.update("UPDATE workspace_alert_group SET listing_count = ? WHERE client_id = ? AND id = ?", listingCount, clientId, groupId);
    }

    // ------------------------------------------------------------------ what a send and a page read

    /**
     * The open alerts of the client whose listing is live, with their account and project as they are now.
     *
     * @param ownerId only the listings this person is responsible for, or null
     * @param projects only the alerts of these projects, or null for every project; an empty collection matches nothing
     */
    public List<OpenAlert> openAlerts(UUID clientId, UUID ownerId, Collection<UUID> projects) {
        if (projects != null && projects.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder("SELECT " + ALERT_COLUMNS + ", a.project_id AS now_project, p.name AS project_name, l.sku, a.id AS account_id, "
                + "a.name AS account_name, l.owner_account_id, l.status AS listing_status, EXISTS (SELECT 1 FROM workspace_alert_dismissal d WHERE d.alert_id = w.id "
                + "AND d.client_id = w.client_id AND d.confirmed_at IS NULL AND d.rejected_at IS NULL) AS asked FROM workspace_alert w "
                + "JOIN workspace_listing l ON l.id = w.listing_id AND l.client_id = w.client_id AND l.deleted_at IS NULL "
                + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "JOIN workspace_project p ON p.id = a.project_id AND p.client_id = a.client_id "
                + "WHERE w.client_id = ? AND w.status IN ('NEW', 'IN_PROGRESS')");
        if (ownerId != null) {
            sql.append(" AND l.owner_account_id = ?");
        }
        if (projects != null) {
            sql.append(" AND a.project_id = ANY (?)");
        }
        sql.append(" ORDER BY lower(p.name), p.id, l.sku, w.mark_label, w.id");
        return jdbc.query(sql.toString(), (PreparedStatementSetter) ps -> {
            int i = 1;
            ps.setObject(i++, clientId);
            if (ownerId != null) {
                ps.setObject(i++, ownerId);
            }
            if (projects != null) {
                uuids(ps, i, projects);
            }
        }, (RowMapper<OpenAlert>) (rs, n) -> new OpenAlert(alert(rs), rs.getObject("now_project", UUID.class), rs.getString("project_name"),
                rs.getString("sku"), rs.getObject("account_id", UUID.class), rs.getString("account_name"), rs.getObject("owner_account_id", UUID.class),
                rs.getString("listing_status"), rs.getBoolean("asked")));
    }

    /** The members of every project of the client, in one statement: project, then person, then role. */
    public Map<UUID, Map<UUID, ProjectRole>> members(UUID clientId) {
        Map<UUID, Map<UUID, ProjectRole>> members = new HashMap<>();
        jdbc.query("SELECT project_id, account_id, role FROM workspace_project_member WHERE client_id = ? AND enabled", (RowCallbackHandler) rs ->
                members.computeIfAbsent(rs.getObject(1, UUID.class), p -> new LinkedHashMap<>())
                        .put(rs.getObject(2, UUID.class), ProjectRole.valueOf(rs.getString(3))), clientId);
        return members;
    }

    /** What was sent about the alerts and groups that are still open. */
    public List<Delivery> deliveries(UUID clientId) {
        return jdbc.query("SELECT d.alert_id, d.group_id, d.recipient_id, d.kind, d.sent_at, d.sent_on FROM workspace_alert_delivery d WHERE d.client_id = ? "
                + "AND (d.alert_id IN (SELECT w.id FROM workspace_alert w WHERE w.client_id = ? AND w.status IN ('NEW', 'IN_PROGRESS')) "
                + "OR d.group_id IN (SELECT g.group_id FROM workspace_alert g WHERE g.client_id = ? AND g.status IN ('NEW', 'IN_PROGRESS') "
                + "AND g.group_id IS NOT NULL))", (rs, n) -> new Delivery(rs.getObject("alert_id", UUID.class), rs.getObject("group_id", UUID.class),
                rs.getObject("recipient_id", UUID.class), DeliveryKind.valueOf(rs.getString("kind")), instant(rs, "sent_at"),
                rs.getDate("sent_on").toLocalDate()), clientId, clientId, clientId);
    }

    /** Who already got the daily summary on this day. */
    public Set<UUID> summarised(UUID clientId, LocalDate day) {
        return new HashSet<>(jdbc.queryForList("SELECT DISTINCT recipient_id FROM workspace_alert_delivery WHERE client_id = ? AND sent_on = ? "
                + "AND kind <> 'IMMEDIATE'", UUID.class, clientId, date(day)));
    }

    /** The projects with an audit still waiting or working: their alerts are not sent at once yet, so a group is not told in pieces. */
    public Set<UUID> projectsBeingAudited(UUID clientId) {
        return new HashSet<>(jdbc.queryForList("SELECT DISTINCT a.project_id FROM workspace_audit_run r JOIN workspace_account a ON a.id = r.account_id "
                + "AND a.client_id = r.client_id WHERE r.client_id = ? AND r.status IN ('QUEUED', 'RUNNING') AND a.project_id IS NOT NULL", UUID.class,
                clientId));
    }

    /** One e-mail of a send: who got it and how many listings it spoke of. */
    public record Mailed(UUID recipientId, int listings) {
    }

    /** Writes what a send delivered: one statement for the deliveries and one for the e-mails, whatever their number. */
    public void record(UUID clientId, List<Delivery> deliveries, List<Mailed> mails, LocalDate day, Instant at) {
        if (!deliveries.isEmpty()) {
            jdbc.update("INSERT INTO workspace_alert_delivery (client_id, alert_id, group_id, recipient_id, kind, sent_at, sent_on) "
                    + "SELECT ?, t.alert_id, t.group_id, t.recipient_id, t.kind, ?, ? FROM unnest(?::uuid[], ?::uuid[], ?::uuid[], ?::text[]) "
                    + "AS t(alert_id, group_id, recipient_id, kind) ON CONFLICT (alert_id, group_id, recipient_id, kind) "
                    + "DO UPDATE SET sent_at = EXCLUDED.sent_at, sent_on = EXCLUDED.sent_on", (PreparedStatementSetter) ps -> {
                ps.setObject(1, clientId);
                ps.setTimestamp(2, ts(at));
                ps.setDate(3, date(day));
                var connection = ps.getConnection();
                ps.setArray(4, connection.createArrayOf("uuid", deliveries.stream().map(Delivery::alertId).toArray(UUID[]::new)));
                ps.setArray(5, connection.createArrayOf("uuid", deliveries.stream().map(Delivery::groupId).toArray(UUID[]::new)));
                ps.setArray(6, connection.createArrayOf("uuid", deliveries.stream().map(Delivery::recipientId).toArray(UUID[]::new)));
                ps.setArray(7, connection.createArrayOf("text", deliveries.stream().map(d -> d.kind().name()).toArray(String[]::new)));
            });
        }
        if (!mails.isEmpty()) {
            jdbc.update("INSERT INTO workspace_alert_log (client_id, recipient_id, sent_on, listing_count) SELECT ?, t.recipient_id, ?, t.listings "
                    + "FROM unnest(?::uuid[], ?::int[]) AS t(recipient_id, listings)", (PreparedStatementSetter) ps -> {
                ps.setObject(1, clientId);
                ps.setDate(2, date(day));
                ps.setArray(3, ps.getConnection().createArrayOf("uuid", mails.stream().map(Mailed::recipientId).toArray(UUID[]::new)));
                ps.setArray(4, ps.getConnection().createArrayOf("int4", mails.stream().map(Mailed::listings).toArray(Integer[]::new)));
            });
        }
    }

    /** The clients that have something to look at: an open alert, or a new trademark risk that may not have an alert yet. */
    public List<UUID> clientsToSweep() {
        return jdbc.queryForList("SELECT client_id FROM workspace_alert WHERE status IN ('NEW', 'IN_PROGRESS') UNION SELECT client_id "
                + "FROM workspace_listing_finding WHERE is_new AND source IN ('CATALOG', 'WATCHLIST')", UUID.class);
    }

    // ------------------------------------------------------------------ false positives

    private static final RowMapper<Dismissal> DISMISSAL = (rs, n) -> new Dismissal(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class),
            rs.getObject("project_id", UUID.class), rs.getObject("alert_id", UUID.class), rs.getString("mark_norm"), rs.getString("phrase_norm"),
            level(rs.getString("level")), rs.getString("reason"), rs.getObject("requested_by", UUID.class), instant(rs, "requested_at"),
            rs.getObject("confirmed_by", UUID.class), instant(rs, "confirmed_at"), rs.getObject("rejected_by", UUID.class), instant(rs, "rejected_at"));

    /** The request of an alert that waits for an answer. */
    public Optional<Dismissal> waitingDismissal(UUID clientId, UUID alertId) {
        return jdbc.query("SELECT * FROM workspace_alert_dismissal WHERE client_id = ? AND alert_id = ? AND confirmed_at IS NULL AND rejected_at IS NULL",
                DISMISSAL, clientId, alertId).stream().findFirst();
    }

    /** The requests of these alerts that wait for an answer, by the id of the alert: one statement. */
    public Map<UUID, Dismissal> waitingDismissals(UUID clientId, Collection<UUID> alertIds) {
        if (alertIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Dismissal> waiting = new HashMap<>();
        jdbc.query("SELECT * FROM workspace_alert_dismissal WHERE client_id = ? AND alert_id = ANY (?) AND confirmed_at IS NULL AND rejected_at IS NULL",
                (PreparedStatementSetter) ps -> {
                    ps.setObject(1, clientId);
                    uuids(ps, 2, alertIds);
                }, DISMISSAL).forEach(request -> waiting.put(request.alertId(), request));
        return waiting;
    }

    /** @return false when a request already waits */
    public boolean askDismissal(Dismissal d) {
        return jdbc.update("INSERT INTO workspace_alert_dismissal (id, client_id, project_id, alert_id, mark_norm, phrase_norm, level, reason, requested_by, "
                + "requested_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (alert_id) WHERE confirmed_at IS NULL AND rejected_at IS NULL DO NOTHING",
                d.id(), d.clientId(), d.projectId(), d.alertId(), d.markNorm(), d.phraseNorm(), d.level().code(), d.reason(), d.requestedBy(),
                ts(d.requestedAt())) == 1;
    }

    /** @return false when the request was already answered */
    public boolean answerDismissal(UUID clientId, UUID dismissalId, boolean confirmed, UUID by, Instant at) {
        String columns = confirmed ? "confirmed_by = ?, confirmed_at = ?" : "rejected_by = ?, rejected_at = ?";
        return jdbc.update("UPDATE workspace_alert_dismissal SET " + columns + " WHERE client_id = ? AND id = ? AND confirmed_at IS NULL "
                + "AND rejected_at IS NULL", by, ts(at), clientId, dismissalId) == 1;
    }

    /** The other open alerts of the same set (mark, phrase, project). */
    public List<Alert> openOfSet(UUID clientId, UUID projectId, String markNorm, String phraseNorm) {
        return jdbc.query("SELECT " + ALERT_COLUMNS + " FROM workspace_alert w WHERE w.client_id = ? AND w.project_id = ? AND w.mark_norm = ? "
                + "AND w.phrase_norm = ? AND w.status IN ('NEW', 'IN_PROGRESS')", ALERT, clientId, projectId, markNorm, phraseNorm);
    }
}
