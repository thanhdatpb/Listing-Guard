package com.thanhdatpb.listingguard.api.app.files;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.ads.AdsService;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * "Trạng thái file" (ADR-101): one row for each produced file (flat-file export, removal file, ads bulk export), newest first. A status is never typed: it is
 * derived from the latest Processing Report put on the export, or the latest results file of the ads batch. Counts and ids only, no SKU.
 */
@Component
@AppNavEnabled
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class FileStatusScreen {

    /** The most rows the list shows. */
    static final int ROWS = 200;

    public enum FileKind {
        FLAT_FILE, REMOVAL, ADS
    }

    public enum FileState {
        WAITING, DONE, ERRORS
    }

    @Schema(name = "FileStatusAccount")
    public record Account(UUID id, String name) {
    }

    /**
     * @param person        who made the file, null when that is not recorded
     * @param unknownLevels rows of the report whose level is not a known one: they count as warnings, so a person still looks at them
     * @param href          the stored report or the batch with its results, null while there is nothing to open
     */
    @Schema(name = "FileStatusRow")
    public record Row(String id, FileKind kind, String at, @Schema(nullable = true) String person, String account, int rows, FileState status, int errors,
                      int unknownLevels, @Schema(nullable = true) String href) {
    }

    /** {@code more}: there are older files than the ones listed. */
    @Schema(name = "FileStatusPage")
    public record Page(List<Account> accounts, List<Row> files, boolean adsShown, boolean more) {
    }

    private record Dated(Instant at, Row row) {
    }

    private final WorkspaceAccess access;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final JdbcTemplate jdbc;
    private final ObjectProvider<AdsService> ads;

    FileStatusScreen(WorkspaceAccess access, ConsoleAccountRoles roles, ConsoleMessages messages, JdbcTemplate jdbc, ObjectProvider<AdsService> ads) {
        this.access = access;
        this.roles = roles;
        this.messages = messages;
        this.jdbc = jdbc;
        this.ads = ads;
    }

    /** {@code account}, {@code kind} and {@code state}: null for all of them. */
    public Page page(Actor actor, UUID account, FileKind kind, FileState state) {
        List<SellerAccount> visible = access.accounts(actor);
        Map<UUID, String> names = new java.util.HashMap<>();
        visible.forEach(a -> names.put(a.id(), a.name()));
        List<SellerAccount> asked = visible.stream().filter(a -> account == null || a.id().equals(account)).toList();
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<Dated> found = new ArrayList<>();
        AdsService adsFiles = ads.getIfAvailable();
        if (kind != FileKind.ADS && !asked.isEmpty()) {
            found.addAll(exports(actor, asked, kind, state, names, emails));
        }
        if (adsFiles != null && (kind == null || kind == FileKind.ADS)) {
            for (var file : adsFiles.exportedFiles(actor, asked, 500)) {
                FileState is = file.result() == null ? FileState.WAITING : file.errors() == 0 ? FileState.DONE : FileState.ERRORS;
                if (state == null || state == is) {
                    String href = "/ads?account=" + file.account() + "&batch=" + file.batch();
                    found.add(new Dated(file.at(), new Row("ads-" + file.batch(), FileKind.ADS, ConsoleDates.dateTime(messages, file.at()),
                            email(emails, file.exportedBy()), names.get(file.account()), file.rows(), is, file.errors(), 0, href)));
                }
            }
        }
        found.sort(Comparator.comparing(Dated::at).reversed());
        return new Page(visible.stream().map(a -> new Account(a.id(), a.name())).toList(), found.stream().limit(ROWS).map(Dated::row).toList(),
                adsFiles != null, found.size() > ROWS);
    }

    private static String email(Map<UUID, String> emails, UUID person) {
        return person == null ? null : emails.get(person);
    }

    /** The flat files and the removal files, filtered in the statement so that the limit holds after the filters; one more than the list shows. */
    private List<Dated> exports(Actor actor, List<SellerAccount> asked, FileKind kind, FileState state, Map<UUID, String> names, Map<UUID, String> emails) {
        String kinds = kind == null ? "" : kind == FileKind.REMOVAL ? " AND e.export_scope = 'REMOVE'" : " AND e.export_scope IS DISTINCT FROM 'REMOVE'";
        String states = state == null ? "" : switch (state) {
            case WAITING -> " AND f.id IS NULL";
            case DONE -> " AND f.error_count = 0";
            case ERRORS -> " AND f.error_count > 0";
        };
        return jdbc.query("SELECT e.id, e.exported_at, e.exported_by, e.account_id, e.listing_count, e.export_scope, f.id AS report_id, f.error_count, "
                        + "(SELECT count(*) FROM workspace_feed_report_row r WHERE r.client_id = f.client_id AND r.report_id = f.id AND r.raw_level IS NOT NULL) AS unknown_levels "
                        + "FROM workspace_export_log e LEFT JOIN LATERAL (SELECT x.id, x.client_id, x.error_count FROM workspace_feed_report x "
                        + "WHERE x.client_id = e.client_id AND x.export_log_id = e.id ORDER BY x.uploaded_at DESC, x.id DESC LIMIT 1) f ON TRUE "
                        + "WHERE e.client_id = ? AND e.account_id = ANY (?) AND e.format <> 'ETSY_POSTED'" + kinds + states
                        + " ORDER BY e.exported_at DESC, e.id DESC LIMIT ?",
                (rs, n) -> {
                    Instant at = rs.getObject("exported_at", OffsetDateTime.class).toInstant();
                    UUID account = rs.getObject("account_id", UUID.class);
                    long report = rs.getLong("report_id");
                    boolean reported = !rs.wasNull();
                    int errors = rs.getInt("error_count");
                    FileState is = !reported ? FileState.WAITING : errors == 0 ? FileState.DONE : FileState.ERRORS;
                    return new Dated(at, new Row("export-" + rs.getLong("id"), "REMOVE".equals(rs.getString("export_scope")) ? FileKind.REMOVAL : FileKind.FLAT_FILE,
                            ConsoleDates.dateTime(messages, at), email(emails, rs.getObject("exported_by", UUID.class)), names.get(account), rs.getInt("listing_count"),
                            is, errors, rs.getInt("unknown_levels"), reported ? "/export/feed-report?account=" + account + "&report=" + report : null));
                }, actor.clientId(), asked.stream().map(SellerAccount::id).toArray(UUID[]::new), ROWS + 1);
    }
}
