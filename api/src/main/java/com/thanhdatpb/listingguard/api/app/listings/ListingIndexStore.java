package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The statements of the list of listings (ADR-085). A row is a set: an Amazon parent with its variations, or a listing that stands alone (an Etsy listing, or
 * an Amazon one with no variation). What the sets are told apart by (the status of the parent, the person responsible, the account) is read here; what needs
 * attention comes from the work queue ({@link ListingAttention}) and arrives as the ids to order or to keep. Every statement is scoped by the client and the
 * projects.
 */
@Repository
@AppNavEnabled
public class ListingIndexStore {

    /** What narrows the list: the person's filters and the projects they may see. */
    public record Scope(UUID clientId, Collection<UUID> projectIds, UUID accountId, UUID ownerId, boolean noOwner, String query) {
    }

    /** One set of the page. {@code variants} are the variations of an Amazon parent; {@code updatedAt} the latest change of the set. */
    public record Row(UUID id, UUID accountId, String accountName, Marketplace marketplace, String sku, String title, ListingStatus status, UUID ownerId,
                      int variants, Instant updatedAt) {
    }

    public record PageOf(List<Row> rows, long total) {
    }

    /** The sets of a scope by status, and how many of each need attention. */
    public record Counts(Map<ListingStatus, long[]> byStatus) {

        public long all() {
            return byStatus.values().stream().mapToLong(count -> count[0]).sum();
        }

        public long in(Collection<ListingStatus> statuses) {
            return statuses.stream().mapToLong(status -> byStatus.getOrDefault(status, new long[2])[0]).sum();
        }

        public long attention() {
            return byStatus.values().stream().mapToLong(count -> count[1]).sum();
        }
    }

    /** What the person has in the projects, without any filter: the accounts, the ones they are responsible for, and whether there is any listing at all. */
    public record Header(int accounts, int mine, boolean any) {
    }

    private static final String ROOT = "(a.marketplace <> 'AMAZON' OR l.parent_sku IS NULL)";
    private static final String FROM = " FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id";

    private final JdbcTemplate jdbc;

    public ListingIndexStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static UUID[] array(Collection<UUID> ids) {
        return ids.toArray(UUID[]::new);
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    /** The WHERE of a scope, after the sets' own condition: the arguments follow the question marks in order. */
    private static String where(Scope scope, List<Object> args) {
        StringBuilder where = new StringBuilder(" WHERE l.client_id = ? AND l.deleted_at IS NULL AND " + ROOT + " AND a.project_id = ANY (?)");
        args.add(scope.clientId());
        args.add(array(scope.projectIds()));
        if (scope.accountId() != null) {
            where.append(" AND l.account_id = ?");
            args.add(scope.accountId());
        }
        if (scope.noOwner()) {
            where.append(" AND l.owner_account_id IS NULL");
        } else if (scope.ownerId() != null) {
            where.append(" AND l.owner_account_id = ?");
            args.add(scope.ownerId());
        }
        String query = scope.query() == null ? "" : scope.query().strip();
        if (!query.isEmpty()) {
            String like = "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            // the title and the SKU of the set, or the SKU of one of its variations (a child found by its SKU brings its set)
            where.append(" AND (l.sku ILIKE ? ESCAPE '\\' OR l.title ILIKE ? ESCAPE '\\' OR (a.marketplace = 'AMAZON' AND EXISTS (SELECT 1 FROM workspace_listing c "
                    + "WHERE c.client_id = l.client_id AND c.account_id = l.account_id AND c.parent_sku = l.sku AND c.deleted_at IS NULL AND c.sku ILIKE ? ESCAPE '\\')))");
            args.add(like);
            args.add(like);
            args.add(like);
        }
        return where.toString();
    }

    /**
     * One page of the sets with one of these statuses, in the order of {@code ranked} (the sets that need attention, the most urgent first) and then the latest
     * change. With {@code only} the page holds those sets and no others (the tab "Cần xử lý", or a cause the person chose). The total comes with the page. The
     * variations and the latest change of each set of the page are read in the same statement, after the page was cut.
     */
    public PageOf page(Scope scope, Collection<ListingStatus> statuses, List<UUID> ranked, boolean only, int number, int size) {
        List<Object> args = new ArrayList<>();
        args.add(array(ranked));
        String where = where(scope, args);
        if (!statuses.isEmpty()) {
            where += " AND l.status = ANY (?)";
            args.add(statuses.stream().map(ListingStatus::name).toArray(String[]::new));
        }
        args.add(size);
        args.add((long) Math.max(0, number - 1) * size);
        String order = "(w.ord IS NULL), w.ord, l.updated_at DESC, l.sku, l.id";
        String sql = "SELECT p.*, v.variants, v.changed FROM (SELECT l.id, l.account_id, a.name AS account_name, a.marketplace, l.sku, l.title, l.status, "
                + "l.owner_account_id, l.updated_at, COUNT(*) OVER () AS total, row_number() OVER (ORDER BY " + order + ") AS rn" + FROM
                + (only ? " JOIN " : " LEFT JOIN ") + "unnest(?::uuid[]) WITH ORDINALITY AS w(id, ord) ON w.id = l.id" + where + " ORDER BY " + order
                + " LIMIT ? OFFSET ?) p LEFT JOIN LATERAL (SELECT count(*) AS variants, max(c.updated_at) AS changed FROM workspace_listing c "
                + "WHERE p.marketplace = 'AMAZON' AND c.client_id = ? AND c.account_id = p.account_id AND c.parent_sku = p.sku AND c.deleted_at IS NULL) v ON TRUE "
                + "ORDER BY p.rn";
        args.add(scope.clientId());
        long[] total = {0};
        List<Row> rows = jdbc.query(sql, (rs, n) -> {
            total[0] = rs.getLong("total");
            Instant own = instant(rs.getObject("updated_at", OffsetDateTime.class));
            Instant child = instant(rs.getObject("changed", OffsetDateTime.class));
            return new Row(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class), rs.getString("account_name"),
                    Marketplace.valueOf(rs.getString("marketplace")), rs.getString("sku"), rs.getString("title"), ListingStatus.valueOf(rs.getString("status")),
                    rs.getObject("owner_account_id", UUID.class), rs.getInt("variants"), child != null && child.isAfter(own) ? child : own);
        }, args.toArray());
        return new PageOf(rows, rows.isEmpty() ? 0 : total[0]);
    }

    /**
     * How many sets there are in each status under the scope, and how many of each are among {@code attention}. With {@code only} the count is of those sets
     * alone (a cause was chosen).
     */
    public Counts counts(Scope scope, List<UUID> attention, List<UUID> only) {
        List<Object> args = new ArrayList<>();
        args.add(array(attention));
        String where = where(scope, args);
        if (only != null) {
            where += " AND l.id = ANY (?)";
            args.add(array(only));
        }
        Map<ListingStatus, long[]> found = new EnumMap<>(ListingStatus.class);
        jdbc.query("SELECT l.status, count(*) AS n, count(*) FILTER (WHERE l.id = ANY (?)) AS attention" + FROM + where + " GROUP BY l.status",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.put(ListingStatus.valueOf(rs.getString("status")),
                        new long[] {rs.getLong("n"), rs.getLong("attention")}), args.toArray());
        return new Counts(found);
    }

    /** The accounts of the projects, the ones the person is responsible for a listing of, and whether the projects hold any listing. */
    public Header header(UUID clientId, Collection<UUID> projectIds, UUID personId) {
        return jdbc.queryForObject("SELECT count(DISTINCT l.account_id) AS accounts, count(DISTINCT l.account_id) FILTER (WHERE l.owner_account_id = ?) AS mine, "
                + "count(*) > 0 AS any" + FROM + " WHERE l.client_id = ? AND l.deleted_at IS NULL AND a.project_id = ANY (?)",
                (rs, n) -> new Header(rs.getInt("accounts"), rs.getInt("mine"), rs.getBoolean("any")), personId, clientId, array(projectIds));
    }
}
