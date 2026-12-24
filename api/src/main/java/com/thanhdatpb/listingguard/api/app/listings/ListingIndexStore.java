package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    /**
     * What narrows the list: the person's filters and the projects they may see. {@code brandAccounts} are the accounts of the chosen brand, null for every
     * brand; {@code store} is the name of a store as it was saved on a listing, null for every store.
     */
    public record Scope(UUID clientId, Collection<UUID> projectIds, UUID accountId, UUID ownerId, boolean noOwner, String query, Collection<UUID> brandAccounts,
                        String store) {
    }

    /** The sets of one account under the list's filters, and how many of them are at each level (ADR-096). */
    public record AccountLevels(UUID accountId, long listings, long fix, long watch, long unchecked) {
    }

    /** One set of the page. {@code variants} are the variations of an Amazon parent; {@code updatedAt} the latest change of the set. */
    public record Row(UUID id, UUID accountId, String accountName, Marketplace marketplace, String sku, String title, ListingStatus status, UUID ownerId,
                      int variants, Instant updatedAt, boolean unchecked) {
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
    public record Header(int accounts, int mine, boolean any, List<String> stores) {
    }

    private static final String ROOT = "(a.marketplace <> 'AMAZON' OR l.parent_sku IS NULL)";
    private static final String FROM = " FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id";

    /** A listing {@code m} with its audit {@code au} that no current result answers for: none, one of older content, or one whose trademark part is owed. */
    private static final String STALE = "(au.listing_id IS NULL OR au.content_hash IS DISTINCT FROM m.content_hash OR au.trademark_reason IS NULL "
            + "OR au.readings_hash IS DISTINCT FROM m.readings_hash "
            + "OR au.trademark_reason IN ('UNAVAILABLE', 'INCOMPLETE'))";
    private static final String AUDIT_OF_M = " FROM workspace_listing m LEFT JOIN workspace_listing_audit au ON au.listing_id = m.id AND au.client_id = m.client_id ";

    /** Whether the set whose root is {@code root} (an alias with id, client_id, account_id, sku and marketplace) holds a listing that was not checked. */
    private static String unchecked(String root, String marketplace) {
        return "(EXISTS (SELECT 1" + AUDIT_OF_M + "WHERE m.client_id = " + root + ".client_id AND m.id = " + root + ".id AND " + STALE + ") OR (" + marketplace
                + " = 'AMAZON' AND EXISTS (SELECT 1" + AUDIT_OF_M + "WHERE m.client_id = " + root + ".client_id AND m.account_id = " + root
                + ".account_id AND m.parent_sku = " + root + ".sku AND m.deleted_at IS NULL AND " + STALE + ")))";
    }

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
        if (scope.brandAccounts() != null) {
            where.append(" AND l.account_id = ANY (?)");
            args.add(array(scope.brandAccounts()));
        }
        if (scope.store() != null) {
            where.append(" AND l.store_account_name = ?");
            args.add(scope.store());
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
        String sql = "SELECT p.*, v.variants, v.changed, " + unchecked("p", "p.marketplace") + " AS unchecked FROM (SELECT l.client_id, l.id, l.account_id, "
                + "a.name AS account_name, a.marketplace, l.sku, l.title, l.status, "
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
                    rs.getObject("owner_account_id", UUID.class), rs.getInt("variants"), child != null && child.isAfter(own) ? child : own,
                    rs.getBoolean("unchecked"));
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

    /**
     * How many sets each person is responsible for, by person and then by project (ADR-126): what the list counts under "all" with that person and that project
     * chosen and no other filter.
     */
    public Map<UUID, Map<UUID, Long>> inCharge(UUID clientId, Collection<UUID> projectIds) {
        Map<UUID, Map<UUID, Long>> found = new HashMap<>();
        if (projectIds.isEmpty()) {
            return found;
        }
        List<Object> args = new ArrayList<>();
        String where = where(new Scope(clientId, projectIds, null, null, false, null, null, null), args);
        jdbc.query("SELECT l.owner_account_id AS person, a.project_id AS project, count(*) AS n" + FROM + where
                        + " AND l.owner_account_id IS NOT NULL GROUP BY l.owner_account_id, a.project_id",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.computeIfAbsent(rs.getObject("person", UUID.class), id -> new HashMap<>())
                        .put(rs.getObject("project", UUID.class), rs.getLong("n")), args.toArray());
        return found;
    }

    /** Which of {@code among} the scope and the statuses of a tab keep: the sets the list by cause counts (ADR-125). */
    public Set<UUID> kept(Scope scope, Collection<ListingStatus> statuses, Collection<UUID> among) {
        if (among.isEmpty()) {
            return Set.of();
        }
        List<Object> args = new ArrayList<>();
        String where = where(scope, args) + " AND l.id = ANY (?)";
        args.add(array(among));
        if (!statuses.isEmpty()) {
            where += " AND l.status = ANY (?)";
            args.add(statuses.stream().map(ListingStatus::name).toArray(String[]::new));
        }
        return new HashSet<>(jdbc.queryForList("SELECT l.id" + FROM + where, UUID.class, args.toArray()));
    }

    /**
     * The levels of the sets of each account under the scope and the statuses of the tab, in one statement. {@code fix} and {@code watch} are the sets the work
     * queue says so of; a set that was not checked counts as unchecked only, whatever an older result said of it.
     */
    public List<AccountLevels> levels(Scope scope, Collection<ListingStatus> statuses, List<UUID> only, List<UUID> fix, List<UUID> watch) {
        List<Object> args = new ArrayList<>();
        args.add(array(fix));
        args.add(array(watch));
        String where = where(scope, args);
        if (!statuses.isEmpty()) {
            where += " AND l.status = ANY (?)";
            args.add(statuses.stream().map(ListingStatus::name).toArray(String[]::new));
        }
        if (only != null) {
            where += " AND l.id = ANY (?)";
            args.add(array(only));
        }
        return jdbc.query("SELECT s.account_id, count(*) AS n, count(*) FILTER (WHERE NOT s.unchecked AND s.fix) AS fix, "
                + "count(*) FILTER (WHERE NOT s.unchecked AND s.watch) AS watch, count(*) FILTER (WHERE s.unchecked) AS unchecked FROM (SELECT l.account_id, "
                + "l.id = ANY (?) AS fix, l.id = ANY (?) AS watch, " + unchecked("l", "a.marketplace") + " AS unchecked" + FROM + where
                + ") s GROUP BY s.account_id", (rs, n) -> new AccountLevels(rs.getObject("account_id", UUID.class), rs.getLong("n"), rs.getLong("fix"),
                        rs.getLong("watch"), rs.getLong("unchecked")), args.toArray());
    }

    /** Roots with a current Amazon ERROR in their latest matched report. */
    public List<UUID> feedErrorIds(UUID clientId, Collection<UUID> projectIds) {
        return jdbc.queryForList("""
                WITH latest AS (
                  SELECT DISTINCT ON (r.listing_id) r.listing_id, r.report_id, r.matched_content_hash
                  FROM workspace_feed_report_row r JOIN workspace_feed_report f ON f.id = r.report_id AND f.client_id = r.client_id
                  WHERE r.client_id = ? AND r.listing_id IS NOT NULL
                  ORDER BY r.listing_id, f.uploaded_at DESC, f.id DESC
                )
                SELECT DISTINCT COALESCE(parent.id, l.id) FROM latest x
                JOIN workspace_listing l ON l.id = x.listing_id AND l.client_id = ? AND l.deleted_at IS NULL
                JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id
                LEFT JOIN workspace_listing parent ON parent.client_id = l.client_id AND parent.account_id = l.account_id
                    AND parent.sku = l.parent_sku AND parent.deleted_at IS NULL
                WHERE a.project_id = ANY (?) AND l.content_hash = x.matched_content_hash
                  AND EXISTS (SELECT 1 FROM workspace_feed_report_row e WHERE e.client_id = l.client_id
                      AND e.report_id = x.report_id AND e.listing_id = l.id AND e.severity = 'ERROR')
                """, UUID.class, clientId, clientId, array(projectIds));
    }

    /** The listings of the set of a root: itself and, for an Amazon parent, its variations. */
    public List<UUID> members(UUID clientId, UUID rootId) {
        return jdbc.queryForList("SELECT m.id FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "JOIN workspace_listing m ON m.client_id = l.client_id AND m.account_id = l.account_id AND m.deleted_at IS NULL AND (m.id = l.id "
                + "OR (a.marketplace = 'AMAZON' AND m.parent_sku = l.sku)) WHERE l.id = ? AND l.client_id = ?", UUID.class, rootId, clientId);
    }

    /** {@link #members} of several sets in one statement. */
    public List<UUID> membersOf(UUID clientId, Collection<UUID> rootIds) {
        return jdbc.queryForList("SELECT DISTINCT m.id FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "JOIN workspace_listing m ON m.client_id = l.client_id AND m.account_id = l.account_id AND m.deleted_at IS NULL AND (m.id = l.id "
                + "OR (a.marketplace = 'AMAZON' AND m.parent_sku = l.sku)) WHERE l.client_id = ? AND l.id = ANY (?)", UUID.class, clientId, array(rootIds));
    }

    /** The accounts of the projects, the ones the person is responsible for a listing of, and whether the projects hold any listing. */
    public Header header(UUID clientId, Collection<UUID> projectIds, UUID personId) {
        return jdbc.queryForObject("SELECT count(DISTINCT l.account_id) AS accounts, count(DISTINCT l.account_id) FILTER (WHERE l.owner_account_id = ?) AS mine, "
                + "count(*) > 0 AS any, array_agg(DISTINCT l.store_account_name) FILTER (WHERE l.store_account_name IS NOT NULL) AS stores" + FROM + " WHERE l.client_id = ? AND l.deleted_at IS NULL AND a.project_id = ANY (?)",
                (rs, n) -> new Header(rs.getInt("accounts"), rs.getInt("mine"), rs.getBoolean("any"), rs.getArray("stores") == null ? List.of()
                        : java.util.Arrays.stream((String[]) rs.getArray("stores").getArray()).sorted(String.CASE_INSENSITIVE_ORDER).toList()),
                personId, clientId, array(projectIds));
    }
}
