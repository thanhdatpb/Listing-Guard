package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Page;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * What has not been exported yet (ADR-070 §4, §5): which rows of a set are new, changed or stopped since the last export, and which sets have any. A row is
 * <ul>
 *   <li><b>new</b> when it was added to a set after the set was posted ({@code added_at}) and has no export of its own yet;</li>
 *   <li><b>changed</b> when it was exported and its content is not the content of that export ({@code exported_hash} against {@code content_hash}: the same test the
 *       "needs to be exported again" mark makes, ADR-064 §4), and it is not stopped;</li>
 *   <li><b>stopped</b> when it was stopped after its last export, so the marketplace still has it.</li>
 * </ul>
 * Nothing here reads a cell of a listing: ids, counts, hashes and times. Every statement starts from {@code client_id = ?}.
 */
@Repository
@VariationsEnabled
public class FamilyChanges {

    /** What is pending for one row. */
    public enum RowChange {
        NEW, CHANGED, STOPPED
    }

    /** One set (or one listing that stands alone) with something not exported yet. {@code single} is true for a listing that is not a set. */
    public record Pending(UUID accountId, String accountName, String key, UUID rootId, String title, ListingStatus status, UUID ownerId, int children, int added,
                          int changed, int stopped, Instant lastExportedAt, boolean single, boolean orphan) {

        public int total() {
            return added + changed + stopped;
        }
    }

    private final JdbcTemplate jdbc;

    public FamilyChanges(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** What is pending for a row, or null for none; see the class comment. */
    public static RowChange classify(Marks marks) {
        if (marks == null) {
            return null;
        }
        boolean exported = marks.exportedHash() != null;
        if (marks.discontinuedAt() != null) {
            return exported && (marks.exportedAt() == null || marks.exportedAt().isBefore(marks.discontinuedAt())) ? RowChange.STOPPED : null;
        }
        if (marks.addedAt() != null && !exported) {
            return RowChange.NEW;
        }
        return exported && !marks.exportedHash().equals(marks.contentHash()) ? RowChange.CHANGED : null;
    }

    /** Whether a row has ever been exported: the set was posted, so what is new in it is new for the marketplace. */
    public static boolean exportedBefore(Marks marks) {
        return marks != null && marks.exportedHash() != null;
    }

    /**
     * The sets that have something not exported yet, in the order of their account and key, a page of {@code size}. {@code accountId} and {@code ownerId} are optional
     * filters ({@code ownerId} is the person responsible for the parent row); {@code projectIds} limits the accounts to those projects (null: every project, an empty
     * set matches nothing). A new row counts only in a set that has been exported before; a set nobody has exported has no changes, it has not been posted.
     */
    public Page<Pending> pending(UUID clientId, Set<UUID> projectIds, UUID accountId, UUID ownerId, int page, int size) {
        if (projectIds != null && projectIds.isEmpty()) {
            return new Page<>(List.of(), 0, page, size);
        }
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT f.account_id, f.name, f.fam, f.added, f.changed, f.stopped, pr.id AS root_id, pr.title, pr.status, pr.owner_account_id, "
                + "(SELECT MAX(x.exported_at) FROM workspace_listing x WHERE x.client_id = ? AND x.account_id = f.account_id AND COALESCE(x.parent_sku, x.sku) = f.fam "
                + "AND x.deleted_at IS NULL AND x.exported_hash IS NOT NULL) AS last_exported, "
                + "(SELECT COUNT(*) FROM workspace_listing c WHERE c.client_id = ? AND c.account_id = f.account_id AND c.parent_sku = f.fam AND c.deleted_at IS NULL) AS children, "
                + "(SELECT MIN(c.id::text) FROM workspace_listing c WHERE c.client_id = ? AND c.account_id = f.account_id AND COALESCE(c.parent_sku, c.sku) = f.fam "
                + "AND c.deleted_at IS NULL) AS first_id, COUNT(*) OVER () AS total FROM (");
        args.add(clientId);
        args.add(clientId);
        args.add(clientId);
        sql.append("SELECT p.account_id, p.name, p.fam, ");
        sql.append("COUNT(*) FILTER (WHERE p.is_new AND EXISTS (SELECT 1 FROM workspace_listing e WHERE e.client_id = ? AND e.account_id = p.account_id "
                + "AND COALESCE(e.parent_sku, e.sku) = p.fam AND e.exported_hash IS NOT NULL AND e.deleted_at IS NULL)) AS added, ");
        args.add(clientId);
        sql.append("COUNT(*) FILTER (WHERE p.is_changed) AS changed, COUNT(*) FILTER (WHERE p.is_stopped) AS stopped FROM (");
        sql.append("SELECT l.account_id, a.name, COALESCE(l.parent_sku, l.sku) AS fam, "
                + "(l.discontinued_at IS NULL AND l.added_at IS NOT NULL AND l.exported_hash IS NULL) AS is_new, "
                + "(l.discontinued_at IS NULL AND l.exported_hash IS NOT NULL AND l.exported_hash <> l.content_hash) AS is_changed, "
                + "(l.discontinued_at IS NOT NULL AND l.exported_hash IS NOT NULL AND (l.exported_at IS NULL OR l.exported_at < l.discontinued_at)) AS is_stopped "
                + "FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND (l.exported_hash IS NOT NULL OR l.added_at IS NOT NULL)");
        args.add(clientId);
        if (accountId != null) {
            sql.append(" AND l.account_id = ?");
            args.add(accountId);
        }
        if (projectIds != null) {
            sql.append(" AND a.project_id IN (").append(String.join(", ", java.util.Collections.nCopies(projectIds.size(), "?"))).append(")");
            args.addAll(projectIds);
        }
        sql.append(") p GROUP BY p.account_id, p.name, p.fam HAVING COUNT(*) FILTER (WHERE p.is_changed OR p.is_stopped) > 0 OR COUNT(*) FILTER (WHERE p.is_new "
                + "AND EXISTS (SELECT 1 FROM workspace_listing e WHERE e.client_id = ? AND e.account_id = p.account_id AND COALESCE(e.parent_sku, e.sku) = p.fam "
                + "AND e.exported_hash IS NOT NULL AND e.deleted_at IS NULL)) > 0) f ");
        args.add(clientId);
        sql.append("LEFT JOIN workspace_listing pr ON pr.client_id = ? AND pr.account_id = f.account_id AND pr.sku = f.fam AND pr.deleted_at IS NULL ");
        args.add(clientId);
        if (ownerId != null) {
            sql.append("WHERE pr.owner_account_id = ? ");
            args.add(ownerId);
        }
        sql.append("ORDER BY lower(f.name), f.account_id, f.fam LIMIT ? OFFSET ?");
        args.add(size);
        args.add((long) Math.max(0, page - 1) * size);
        long[] total = {0};
        List<Pending> items = jdbc.query(sql.toString(), (rs, n) -> {
            total[0] = rs.getLong("total");
            OffsetDateTime last = rs.getObject("last_exported", OffsetDateTime.class);
            String status = rs.getString("status");
            UUID root = rs.getObject("root_id", UUID.class);
            int children = rs.getInt("children");
            boolean orphan = root == null;
            String firstId = rs.getString("first_id");
            return new Pending(rs.getObject("account_id", UUID.class), rs.getString("name"), rs.getString("fam"), root != null ? root : firstId == null ? null : UUID.fromString(firstId),
                    rs.getString("title"), status == null ? null : ListingStatus.valueOf(status), rs.getObject("owner_account_id", UUID.class), children,
                    rs.getInt("added"), rs.getInt("changed"), rs.getInt("stopped"), last == null ? null : last.toInstant(), children == 0 && !orphan, orphan);
        }, args.toArray());
        return new Page<>(List.copyOf(items), total[0], page, size);
    }
}
