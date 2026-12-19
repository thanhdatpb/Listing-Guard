package com.thanhdatpb.listingguard.api.workspace.feed;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.function.Function;

@Component
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class FeedReportService {
    /** {@code rawLevel} is set only when the report's level was not a known one (the row is then WARNING). */
    public record Item(String sku, String listingId, String severity, String code, String message, String field, boolean edited, String hint,
                       String rawLevel) { }
    public record Result(long id, String layout, int rows, int errors, int warnings, int matched, int unmatched, int unknownLevels,
                         Map<String, List<Item>> listings, List<Item> unknownSkus, List<Item> fileMessages, String project, boolean canAddHint) { }
    /** An export of the account that a report may belong to. {@code removal}: a file that takes listings off Amazon. */
    public record ExportChoice(long id, String exportedAt, boolean removal, int rows) { }
    /** One past upload: what it was and how many, no row of it. */
    public record Summary(long id, String fileName, String uploadedAt, String layout, int rows, int errors, int warnings, int matched,
                          int unmatched, int unknownLevels, int fileMessages) { }

    private static final int HISTORY_LIMIT = 50;

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final WorkspaceProperties properties;
    private final JdbcTemplate jdbc;
    private final FeedReportParser parser = new FeedReportParser();
    private final ErrorHints hints;

    public FeedReportService(WorkspaceAccess access, WorkspaceListings listings, WorkspaceProperties properties, JdbcTemplate jdbc, ErrorHints hints) {
        this.access = access;
        this.listings = listings;
        this.properties = properties;
        this.jdbc = jdbc;
        this.hints = hints;
    }

    /** The upload that takes the nearest earlier export. */
    @Transactional
    public Result upload(WorkspaceAccess.Actor actor, UUID accountId, String fileName, byte[] bytes, TextEncoding encoding) {
        return upload(actor, accountId, fileName, bytes, encoding, null);
    }

    @Transactional
    public Result upload(WorkspaceAccess.Actor actor, UUID accountId, String fileName, byte[] bytes, TextEncoding encoding, Long exportId) {
        var account = access.account(actor, accountId).orElseThrow(() -> new IllegalArgumentException("Account không tồn tại"));
        if (!access.can(actor, Operation.EXPORT, accountId, actor.accountId())) {
            throw new WorkspaceException("forbidden");
        }
        if (account.marketplace() != Marketplace.AMAZON || !account.enabled()) {
            throw new IllegalArgumentException("Tài khoản không nhận Processing Report");
        }
        if (exportId != null && jdbc.queryForObject("SELECT count(*) FROM workspace_export_log WHERE client_id = ? AND account_id = ? AND id = ? "
                + "AND format <> 'ETSY_POSTED'", Integer.class, actor.clientId(), accountId, exportId) != 1) {
            throw new IllegalArgumentException("Lần xuất không thuộc tài khoản này");
        }
        var report = parser.parse(bytes, properties.limits(false), encoding);
        List<FeedReportParser.Row> all = new ArrayList<>(report.fileMessages());
        all.addAll(report.rows());
        if (all.size() > properties.importMaxRows()) {
            throw new IllegalArgumentException("Report vượt quá giới hạn số dòng");
        }
        var matched = listings.existing(actor.clientId(), accountId, report.rows().stream().map(FeedReportParser.Row::sku).distinct().toList());
        int errors = 0, warnings = 0, unknown = 0;
        for (var row : all) {
            if (row.severity() == FeedReportParser.Severity.ERROR) errors++;
            if (row.severity() == FeedReportParser.Severity.WARNING) warnings++;
        }
        for (var row : report.rows()) {
            if (!matched.containsKey(row.sku())) unknown++;
        }
        String safeName = fileName == null ? "report" : fileName.replace('\\', '/');
        safeName = safeName.substring(safeName.lastIndexOf('/') + 1);
        if (safeName.isBlank()) safeName = "report";
        if (safeName.length() > 255) safeName = safeName.substring(0, 255);
        Long id = jdbc.queryForObject("""
                INSERT INTO workspace_feed_report (client_id, account_id, file_name, layout, row_count, error_count, warning_count,
                    unmatched_count, uploaded_by, export_log_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?,
                    COALESCE(?::bigint, (SELECT id FROM workspace_export_log WHERE client_id = ? AND account_id = ? AND exported_at <= now()
                     AND format <> 'ETSY_POSTED' ORDER BY exported_at DESC, id DESC LIMIT 1))) RETURNING id
                """, Long.class, actor.clientId(), accountId, safeName, report.layout().name(), all.size(), errors, warnings,
                unknown, actor.accountId(), exportId, actor.clientId(), accountId);
        List<Object[]> insert = new ArrayList<>();
        for (var row : all) {
            // a file-level message has an empty SKU and never a listing
            var listing = row.sku().isEmpty() ? null : matched.get(row.sku());
            insert.add(new Object[]{actor.clientId(), id, row.sku(), row.severity().name(), row.code(), row.message(), row.field(),
                    listing == null ? null : listing.id(), listing == null ? null : listing.contentHash(), row.rawLevel()});
        }
        jdbc.batchUpdate("""
                INSERT INTO workspace_feed_report_row (client_id, report_id, sku, severity, code, raw_message, field_name, listing_id,
                    matched_content_hash, raw_level)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, insert);
        return result(actor, id);
    }

    /** The exports of the account a report can be put on, newest first: the first is the one taken when none is chosen. */
    /** The Amazon accounts a report may be uploaded for: enabled, and the person may export them. */
    public List<SellerAccount> uploadAccounts(WorkspaceAccess.Actor actor) {
        return access.accounts(actor).stream()
                .filter(a -> a.enabled() && a.marketplace() == Marketplace.AMAZON)
                .filter(a -> access.can(actor, Operation.EXPORT, a.id(), actor.accountId()))
                .toList();
    }

    public List<ExportChoice> exports(WorkspaceAccess.Actor actor, UUID accountId, Function<Instant, String> time) {
        if (access.account(actor, accountId).isEmpty()) throw new IllegalArgumentException("Account không tồn tại");
        return jdbc.query("""
                SELECT id, exported_at, export_scope, listing_count FROM workspace_export_log
                WHERE client_id = ? AND account_id = ? AND format <> 'ETSY_POSTED' ORDER BY exported_at DESC, id DESC LIMIT ?
                """, (rs, n) -> new ExportChoice(rs.getLong(1), time.apply(rs.getTimestamp(2).toInstant()), "REMOVE".equals(rs.getString(3)), rs.getInt(4)),
                actor.clientId(), accountId, HISTORY_LIMIT);
    }

    public List<Item> latestForListing(WorkspaceAccess.Actor actor, UUID listingId) {
        var listing = access.listing(actor, listingId).orElseThrow(() -> new IllegalArgumentException("Listing không tồn tại"));
        List<Long> latest = jdbc.queryForList("""
                SELECT DISTINCT r.report_id FROM workspace_feed_report_row r
                JOIN workspace_feed_report f ON f.id = r.report_id AND f.client_id = r.client_id
                WHERE r.client_id = ? AND r.listing_id = ? ORDER BY r.report_id DESC LIMIT 1
                """, Long.class, actor.clientId(), listingId);
        if (latest.isEmpty()) return List.of();
        UUID project = access.account(actor, listing.accountId()).map(a -> a.projectId()).orElse(null);
        var known = hints.load(actor.clientId(), ErrorHints.Scope.FLAT_FILE_REPORT);
        return jdbc.query("""
                SELECT sku, severity, code, raw_message, field_name, matched_content_hash, raw_level
                FROM workspace_feed_report_row WHERE client_id = ? AND listing_id = ? AND report_id = ? ORDER BY id
                """, (rs, n) -> new Item(rs.getString(1), listingId.toString(), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), !listing.contentHash().equals(rs.getString(6)),
                ErrorHints.pick(known, project, rs.getString(3), rs.getString(4)), rs.getString(7)), actor.clientId(), listingId, latest.getFirst());
    }

    /** The past uploads of an account the actor may see, newest first, with counts only. */
    public List<Summary> history(WorkspaceAccess.Actor actor, UUID accountId, Function<Instant, String> time) {
        if (access.account(actor, accountId).isEmpty()) throw new IllegalArgumentException("Account không tồn tại");
        return jdbc.query("""
                SELECT f.id, f.file_name, f.uploaded_at, f.layout, f.row_count, f.error_count, f.warning_count, f.unmatched_count,
                       c.unknown_levels, c.file_messages
                FROM (SELECT * FROM workspace_feed_report WHERE client_id = ? AND account_id = ? ORDER BY uploaded_at DESC, id DESC LIMIT ?) f
                CROSS JOIN LATERAL (
                    SELECT count(*) FILTER (WHERE r.raw_level IS NOT NULL) AS unknown_levels, count(*) FILTER (WHERE r.sku = '') AS file_messages
                    FROM workspace_feed_report_row r WHERE r.client_id = f.client_id AND r.report_id = f.id
                ) c
                ORDER BY f.uploaded_at DESC, f.id DESC
                """, (rs, n) -> {
            Timestamp at = rs.getTimestamp(3);
            return new Summary(rs.getLong(1), rs.getString(2), time.apply(at.toInstant()), rs.getString(4), rs.getInt(5), rs.getInt(6),
                    rs.getInt(7), rs.getInt(5) - rs.getInt(8) - rs.getInt(10), rs.getInt(8), rs.getInt(9), rs.getInt(10));
        }, actor.clientId(), accountId, HISTORY_LIMIT);
    }

    public Result result(WorkspaceAccess.Actor actor, long id) {
        var head = jdbc.query("SELECT account_id, layout, row_count, error_count, warning_count, unmatched_count FROM workspace_feed_report "
                + "WHERE client_id = ? AND id = ?", (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                rs.getInt(4), rs.getInt(5), rs.getInt(6)}, actor.clientId(), id);
        if (head.isEmpty()) throw new IllegalArgumentException("Report không tồn tại");
        Object[] h = head.getFirst();
        var account = access.account(actor, (UUID) h[0]).orElseThrow(() -> new IllegalArgumentException("Report không tồn tại"));
        var known = hints.load(actor.clientId(), ErrorHints.Scope.FLAT_FILE_REPORT);
        Map<String, List<Item>> groups = new LinkedHashMap<>();
        List<Item> unmatched = new ArrayList<>();
        List<Item> fileMessages = new ArrayList<>();
        int[] unknownLevels = {0};
        jdbc.query("""
                SELECT r.sku, r.listing_id, r.severity, r.code, r.raw_message, r.field_name,
                       l.content_hash IS DISTINCT FROM r.matched_content_hash AS edited, r.raw_level
                FROM workspace_feed_report_row r LEFT JOIN workspace_listing l ON l.id = r.listing_id AND l.client_id = r.client_id
                WHERE r.client_id = ? AND r.report_id = ? ORDER BY r.id
                """, rs -> {
            UUID listingId = rs.getObject(2, UUID.class);
            Item item = new Item(rs.getString(1), listingId == null ? null : listingId.toString(), rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getString(6), rs.getBoolean(7), ErrorHints.pick(known, account.projectId(), rs.getString(4), rs.getString(5)),
                    rs.getString(8));
            if (item.rawLevel() != null) unknownLevels[0]++;
            if (item.sku().isEmpty()) fileMessages.add(item);
            else if (listingId == null) unmatched.add(item);
            else groups.computeIfAbsent(listingId.toString(), ignored -> new ArrayList<>()).add(item);
        }, actor.clientId(), id);
        return new Result(id, (String) h[1], (int) h[2], (int) h[3], (int) h[4], (int) h[2] - (int) h[5] - fileMessages.size(), (int) h[5], unknownLevels[0], groups, unmatched,
                fileMessages, account.projectId() == null ? null : account.projectId().toString(), hints.mayManage(actor, account.projectId()));
    }
}
