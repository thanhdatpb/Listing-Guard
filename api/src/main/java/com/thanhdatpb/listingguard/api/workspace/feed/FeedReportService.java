package com.thanhdatpb.listingguard.api.workspace.feed;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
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
import java.util.Properties;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.io.IOException;

@Component
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class FeedReportService {
    public record Item(String sku, String listingId, String severity, String code, String message, String field, boolean edited, String hint) { }
    public record Result(long id, String layout, int rows, int errors, int warnings, int matched, int unmatched,
                         Map<String, List<Item>> listings, List<Item> unknownSkus) { }

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final WorkspaceProperties properties;
    private final JdbcTemplate jdbc;
    private final FeedReportParser parser = new FeedReportParser();
    private final Properties hints = new Properties();

    public FeedReportService(WorkspaceAccess access, WorkspaceListings listings, WorkspaceProperties properties, JdbcTemplate jdbc) {
        this.access = access;
        this.listings = listings;
        this.properties = properties;
        this.jdbc = jdbc;
        try (var source = FeedReportService.class.getResourceAsStream("/feed-report-hints.properties")) {
            if (source == null) throw new IllegalStateException("Missing report hints");
            hints.load(new InputStreamReader(source, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load report hints", e);
        }
    }

    @Transactional
    public Result upload(WorkspaceAccess.Actor actor, UUID accountId, String fileName, byte[] bytes, TextEncoding encoding) {
        var account = access.account(actor, accountId).orElseThrow(() -> new IllegalArgumentException("Account không tồn tại"));
        if (account.marketplace() != Marketplace.AMAZON || !account.enabled() || !access.can(actor, Operation.EXPORT, accountId, actor.accountId())) {
            throw new IllegalArgumentException("Không có quyền tải report cho tài khoản này");
        }
        var report = parser.parse(bytes, properties.limits(false), encoding);
        if (report.rows().size() > properties.importMaxRows()) {
            throw new IllegalArgumentException("Report vượt quá giới hạn số dòng");
        }
        var matched = listings.existing(actor.clientId(), accountId, report.rows().stream().map(FeedReportParser.Row::sku).distinct().toList());
        int errors = 0, warnings = 0, unknown = 0;
        for (var row : report.rows()) {
            if (row.severity() == FeedReportParser.Severity.ERROR) errors++;
            if (row.severity() == FeedReportParser.Severity.WARNING) warnings++;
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
                    (SELECT id FROM workspace_export_log WHERE client_id = ? AND account_id = ? AND exported_at <= now()
                     ORDER BY exported_at DESC, id DESC LIMIT 1)) RETURNING id
                """, Long.class, actor.clientId(), accountId, safeName, report.layout().name(), report.rows().size(), errors, warnings,
                unknown, actor.accountId(), actor.clientId(), accountId);
        List<Object[]> insert = new ArrayList<>();
        for (var row : report.rows()) {
            var listing = matched.get(row.sku());
            insert.add(new Object[]{actor.clientId(), id, row.sku(), row.severity().name(), row.code(), row.message(), row.field(),
                    listing == null ? null : listing.id(), listing == null ? null : listing.contentHash()});
        }
        jdbc.batchUpdate("""
                INSERT INTO workspace_feed_report_row (client_id, report_id, sku, severity, code, raw_message, field_name, listing_id, matched_content_hash)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, insert);
        return result(actor, id);
    }

    public List<Item> latestForListing(WorkspaceAccess.Actor actor, UUID listingId) {
        var listing = access.listing(actor, listingId).orElseThrow(() -> new IllegalArgumentException("Listing không tồn tại"));
        List<Long> latest = jdbc.queryForList("""
                SELECT DISTINCT r.report_id FROM workspace_feed_report_row r
                JOIN workspace_feed_report f ON f.id = r.report_id AND f.client_id = r.client_id
                WHERE r.client_id = ? AND r.listing_id = ? ORDER BY r.report_id DESC LIMIT 1
                """, Long.class, actor.clientId(), listingId);
        if (latest.isEmpty()) return List.of();
        return jdbc.query("""
                SELECT sku, severity, code, raw_message, field_name, matched_content_hash
                FROM workspace_feed_report_row WHERE client_id = ? AND listing_id = ? AND report_id = ? ORDER BY id
                """, (rs, n) -> new Item(rs.getString(1), listingId.toString(), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), !listing.contentHash().equals(rs.getString(6)), hint(rs.getString(3))), actor.clientId(), listingId, latest.getFirst());
    }

    public Result result(WorkspaceAccess.Actor actor, long id) {
        var head = jdbc.query("SELECT account_id, layout, row_count, error_count, warning_count, unmatched_count FROM workspace_feed_report "
                + "WHERE client_id = ? AND id = ?", (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                rs.getInt(4), rs.getInt(5), rs.getInt(6)}, actor.clientId(), id);
        if (head.isEmpty()) throw new IllegalArgumentException("Report không tồn tại");
        Object[] h = head.getFirst();
        if (access.account(actor, (UUID) h[0]).isEmpty()) throw new IllegalArgumentException("Report không tồn tại");
        Map<String, List<Item>> groups = new LinkedHashMap<>();
        List<Item> unmatched = new ArrayList<>();
        jdbc.query("""
                SELECT r.sku, r.listing_id, r.severity, r.code, r.raw_message, r.field_name,
                       l.content_hash IS DISTINCT FROM r.matched_content_hash AS edited
                FROM workspace_feed_report_row r LEFT JOIN workspace_listing l ON l.id = r.listing_id AND l.client_id = r.client_id
                WHERE r.client_id = ? AND r.report_id = ? ORDER BY r.id
                """, rs -> {
            UUID listingId = rs.getObject(2, UUID.class);
            Item item = new Item(rs.getString(1), listingId == null ? null : listingId.toString(), rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getString(6), rs.getBoolean(7), hint(rs.getString(4)));
            if (listingId == null) unmatched.add(item);
            else groups.computeIfAbsent(listingId.toString(), ignored -> new ArrayList<>()).add(item);
        }, actor.clientId(), id);
        return new Result(id, (String) h[1], (int) h[2], (int) h[3], (int) h[4], (int) h[2] - (int) h[5], (int) h[5], groups, unmatched);
    }

    private String hint(String code) { return code == null ? null : hints.getProperty(code); }
}
