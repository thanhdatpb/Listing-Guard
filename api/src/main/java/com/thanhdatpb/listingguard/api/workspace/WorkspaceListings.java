package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.MarketplaceState;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.LiveStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingSummary;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Page;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * The listings of the workspace, their history and the Amazon Custom rows (ADR-059, V57). The one place that stores listing text. Every
 * statement starts from {@code client_id = ?}; a listing of another client is simply not found. A change is guarded by the listing's
 * {@code version}: an update that finds another version changes nothing and reports it, so two people never overwrite each other.
 */
@Repository
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class WorkspaceListings {

    public static final int PAGE_SIZE = 50;

    private static final String COLUMNS = "id, client_id, account_id, template_id, sku, parent_sku, role, title, data::text AS data, "
            + "fields::text AS fields, content_hash, owner_account_id, status, source, cloned_from, version, created_at, updated_at, deleted_at, "
            + "marketplace_item_id, store_account_name, live_status, live_status_at, design_text";

    /** What an import needs to know of a listing that exists. */
    public record Existing(UUID id, UUID templateId, String contentHash, UUID ownerAccountId, long version, String role,
                           String designText) {

        /** A listing with no printed text. */
        public Existing(UUID id, UUID templateId, String contentHash, UUID ownerAccountId, long version, String role) {
            this(id, templateId, contentHash, ownerAccountId, version, role, null);
        }
    }

    /** One row to write: the new state of a listing, with its history entry's author. */
    public record Write(UUID id, Listing state, ChangeKind kind, UUID changedBy, long expectedVersion) {
    }

    private final JdbcTemplate jdbc;
    private final WorkspaceJson json;
    private final Clock clock;
    private final WorkspaceProperties properties;
    private final RowMapper<Listing> mapper;

    public WorkspaceListings(JdbcTemplate jdbc, com.fasterxml.jackson.databind.ObjectMapper objectMapper, Clock clock,
                             WorkspaceProperties properties) {
        this.jdbc = jdbc;
        this.json = new WorkspaceJson(objectMapper);
        this.clock = clock;
        this.properties = properties;
        this.mapper = (rs, n) -> new Listing(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class),
                rs.getObject("account_id", UUID.class), rs.getObject("template_id", UUID.class), rs.getString("sku"),
                rs.getString("parent_sku"), ListingRole.valueOf(rs.getString("role")), rs.getString("title"),
                json.stringMap(rs.getString("data")), json.tree(rs.getString("fields")), rs.getString("content_hash"),
                rs.getObject("owner_account_id", UUID.class), ListingStatus.valueOf(rs.getString("status")),
                ListingSource.valueOf(rs.getString("source")), rs.getObject("cloned_from", UUID.class), rs.getLong("version"),
                instant(rs.getObject("created_at", OffsetDateTime.class)), instant(rs.getObject("updated_at", OffsetDateTime.class)),
                instant(rs.getObject("deleted_at", OffsetDateTime.class)),
                new MarketplaceState(rs.getString("marketplace_item_id"), rs.getString("store_account_name"),
                        liveStatus(rs.getString("live_status")), instant(rs.getObject("live_status_at", OffsetDateTime.class))),
                rs.getString("design_text"));
    }

    private static LiveStatus liveStatus(String value) {
        return value == null ? null : LiveStatus.valueOf(value);
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    public Optional<Listing> find(UUID clientId, UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_listing WHERE id = ? AND client_id = ? AND deleted_at IS NULL", mapper, id,
                clientId).stream().findFirst();
    }

    /** A listing with the project of its seller account (ADR-066), read in one statement. */
    public record InProject(Listing listing, UUID projectId) {
    }

    public Optional<InProject> findInProject(UUID clientId, UUID id) {
        return jdbc.query("SELECT " + COLUMNS + ", (SELECT a.project_id FROM workspace_account a WHERE a.id = workspace_listing.account_id "
                + "AND a.client_id = workspace_listing.client_id) AS project_id FROM workspace_listing WHERE id = ? AND client_id = ? AND deleted_at IS NULL",
                (rs, n) -> new InProject(mapper.mapRow(rs, n), rs.getObject("project_id", UUID.class)), id, clientId).stream().findFirst();
    }

    /** When a listing was last exported or posted (null: never) and whether it must be exported again, in one statement. */
    public record ReleaseInfo(Instant exportedAt, boolean needsReexport) {
    }

    public ReleaseInfo releaseInfo(UUID clientId, UUID id) {
        return jdbc.query("SELECT exported_at, (deleted_at IS NULL AND status IN ('EXPORTED', 'LIVE') AND exported_hash IS NOT NULL "
                + "AND exported_hash <> content_hash) AS needs FROM workspace_listing WHERE client_id = ? AND id = ?",
                (rs, n) -> new ReleaseInfo(instant(rs.getObject("exported_at", OffsetDateTime.class)), rs.getBoolean("needs")), clientId, id).stream()
                .findFirst().orElse(new ReleaseInfo(null, false));
    }

    /** The listings of an account that have these SKUs and are not deleted, by SKU. */
    public Map<String, Existing> existing(UUID clientId, UUID accountId, Collection<String> skus) {
        Map<String, Existing> found = new HashMap<>();
        List<String> all = new ArrayList<>(skus);
        for (int from = 0; from < all.size(); from += 1000) {
            List<String> chunk = all.subList(from, Math.min(all.size(), from + 1000));
            jdbc.query("SELECT id, sku, template_id, content_hash, owner_account_id, version, role, design_text FROM workspace_listing "
                    + "WHERE client_id = ? AND account_id = ? AND deleted_at IS NULL AND sku = ANY (?)", rs -> {
                found.put(rs.getString("sku"), new Existing(rs.getObject("id", UUID.class), rs.getObject("template_id", UUID.class),
                        rs.getString("content_hash"), rs.getObject("owner_account_id", UUID.class), rs.getLong("version"),
                        rs.getString("role"), rs.getString("design_text")));
            }, clientId, accountId, chunk.toArray(String[]::new));
        }
        return found;
    }

    /** Whether any listing of the account (not deleted) has this SKU. */
    public boolean exists(UUID clientId, UUID accountId, String sku) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM workspace_listing WHERE client_id = ? AND account_id = ? "
                + "AND sku = ? AND deleted_at IS NULL)", Boolean.class, clientId, accountId, sku));
    }

    /** The SKUs among {@code skus} that a listing of the account has, so an import can tell a parent that is not in its file. */
    public java.util.Set<String> existingSkus(UUID clientId, UUID accountId, Collection<String> skus) {
        return new java.util.HashSet<>(existing(clientId, accountId, skus).keySet());
    }

    /** The SKUs of the account's listings that name one of these SKUs as their parent, so a parent row knows it has children. */
    public java.util.Set<String> parentsReferenced(UUID clientId, UUID accountId, Collection<String> skus) {
        java.util.Set<String> parents = new java.util.HashSet<>();
        List<String> all = new ArrayList<>(skus);
        for (int from = 0; from < all.size(); from += 1000) {
            jdbc.query("SELECT DISTINCT parent_sku FROM workspace_listing WHERE client_id = ? AND account_id = ? AND deleted_at IS NULL "
                    + "AND parent_sku = ANY (?)", rs -> {
                parents.add(rs.getString(1));
            }, clientId, accountId, all.subList(from, Math.min(all.size(), from + 1000)).toArray(String[]::new));
        }
        return parents;
    }

    /**
     * Inserts new listings and writes their first history entry, in one batch each. The caller holds the account's lock and a transaction.
     */
    public void insertAll(UUID clientId, List<Write> writes) {
        if (writes.isEmpty()) {
            return;
        }
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.batchUpdate("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, "
                + "content_hash, owner_account_id, status, source, cloned_from, version, created_at, updated_at, marketplace_item_id, design_text) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?)", writes, 500, (ps, w) -> {
            Listing l = w.state();
            int i = 1;
            ps.setObject(i++, w.id());
            ps.setObject(i++, clientId);
            ps.setObject(i++, l.accountId());
            ps.setObject(i++, l.templateId());
            ps.setString(i++, l.sku());
            ps.setString(i++, l.parentSku());
            ps.setString(i++, l.role().name());
            ps.setString(i++, l.title());
            ps.setString(i++, json.write(l.data()));
            ps.setString(i++, json.write(l.fields()));
            ps.setString(i++, l.contentHash());
            ps.setObject(i++, l.ownerAccountId());
            ps.setString(i++, l.status().name());
            ps.setString(i++, l.source().name());
            ps.setObject(i++, l.clonedFrom());
            ps.setTimestamp(i++, now);
            ps.setTimestamp(i++, now);
            ps.setString(i++, l.marketplaceState().itemId());
            ps.setString(i, l.designText());
        });
        writeHistory(clientId, writes, w -> 0L);
    }

    /**
     * Updates listings whose version is the one the caller read. Returns the writes that changed nothing because someone else changed the
     * listing first; the caller reports them and does not retry.
     */
    public List<Write> updateAll(UUID clientId, List<Write> writes) {
        if (writes.isEmpty()) {
            return List.of();
        }
        Timestamp now = Timestamp.from(clock.instant());
        int[][] counts = jdbc.batchUpdate("UPDATE workspace_listing SET template_id = ?, parent_sku = ?, role = ?, title = ?, data = ?::jsonb, "
                + "fields = ?::jsonb, content_hash = ?, owner_account_id = ?, marketplace_item_id = COALESCE(?, marketplace_item_id), design_text = ?, "
                + "version = version + 1, updated_at = ? "
                + "WHERE id = ? AND client_id = ? AND version = ? AND deleted_at IS NULL", writes, 500, (ps, w) -> {
            Listing l = w.state();
            int i = 1;
            ps.setObject(i++, l.templateId());
            ps.setString(i++, l.parentSku());
            ps.setString(i++, l.role().name());
            ps.setString(i++, l.title());
            ps.setString(i++, json.write(l.data()));
            ps.setString(i++, json.write(l.fields()));
            ps.setString(i++, l.contentHash());
            ps.setObject(i++, l.ownerAccountId());
            ps.setString(i++, l.marketplaceState().itemId());
            ps.setString(i++, l.designText());
            ps.setTimestamp(i++, now);
            ps.setObject(i++, w.id());
            ps.setObject(i++, clientId);
            ps.setLong(i, w.expectedVersion());
        });
        List<Write> conflicts = new ArrayList<>();
        List<Write> done = new ArrayList<>();
        int index = 0;
        for (int[] chunk : counts) {
            for (int count : chunk) {
                (count == 1 ? done : conflicts).add(writes.get(index++));
            }
        }
        // the history entry carries the version the row now has
        writeHistory(clientId, done, w -> w.expectedVersion() + 1);
        trimHistory(clientId, done.stream().map(Write::id).toList());
        return conflicts;
    }

    /** Whoever counts listings (ADR-074) hears that one changed; with nothing listening this does nothing. */
    private org.springframework.context.ApplicationEventPublisher events;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEvents(org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
    }

    private void touched(UUID clientId, UUID accountId, UUID listingId) {
        if (events != null) {
            events.publishEvent(new WorkspaceEvents.DataTouched(clientId, accountId, listingId));
        }
    }

    private void writeHistory(UUID clientId, List<Write> writes, java.util.function.ToLongFunction<Write> version) {
        writes.stream().map(w -> w.state().accountId()).distinct().forEach(accountId -> touched(clientId, accountId, null));
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.batchUpdate("INSERT INTO workspace_listing_history (client_id, listing_id, version, change_kind, data, fields, status, "
                + "owner_account_id, changed_by, changed_at, design_text) VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?)", writes, 500, (ps, w) -> {
            Listing l = w.state();
            ps.setObject(1, clientId);
            ps.setObject(2, w.id());
            ps.setLong(3, version.applyAsLong(w));
            ps.setString(4, w.kind().name());
            ps.setString(5, json.write(l.data()));
            ps.setString(6, json.write(l.fields()));
            ps.setString(7, l.status().name());
            ps.setObject(8, l.ownerAccountId());
            ps.setObject(9, w.changedBy());
            ps.setTimestamp(10, now);
            ps.setString(11, l.designText());
        });
    }

    /** Keeps entries within the newest version count or the configured age window. */
    void trimHistory(UUID clientId, Collection<UUID> listingIds) {
        if (listingIds.isEmpty()) {
            return;
        }
        List<UUID> all = new ArrayList<>(listingIds);
        for (int from = 0; from < all.size(); from += 1000) {
            jdbc.update("DELETE FROM workspace_listing_history WHERE id IN (SELECT id FROM (SELECT id, row_number() OVER (PARTITION BY listing_id "
                    + "ORDER BY id DESC) AS rn, changed_at FROM workspace_listing_history WHERE client_id = ? AND listing_id = ANY (?)) ranked "
                    + "WHERE rn > ? AND changed_at < now() - make_interval(days => ?))",
                    clientId, all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new), properties.historyKeep(), properties.historyKeepDays());
        }
    }

    /** The kept versions of a listing, newest first. */
    public List<HistoryEntry> history(UUID clientId, UUID listingId) {
        return jdbc.query("SELECT version, change_kind, status, owner_account_id, changed_by, changed_at FROM workspace_listing_history "
                + "WHERE client_id = ? AND listing_id = ? ORDER BY id DESC", (rs, n) -> new HistoryEntry(rs.getLong("version"),
                ChangeKind.valueOf(rs.getString("change_kind")), ListingStatus.valueOf(rs.getString("status")),
                rs.getObject("owner_account_id", UUID.class), rs.getObject("changed_by", UUID.class),
                rs.getObject("changed_at", OffsetDateTime.class).toInstant()), clientId, listingId);
    }

    public record HistoryEntry(long version, ChangeKind kind, ListingStatus status, UUID ownerAccountId, UUID changedBy, Instant changedAt) {
    }

    /**
     * Who changed these listings last and when (FLAT-1): the newest entry of their kept history, in one statement whatever the number of listings (a set
     * passes all its members); empty when none is kept. {@code changedBy} is null for a change no person made.
     */
    public Optional<LastChange> lastChange(UUID clientId, Collection<UUID> listingIds) {
        if (listingIds.isEmpty()) {
            return Optional.empty();
        }
        List<UUID> ids = List.copyOf(listingIds);
        return jdbc.query(con -> {
            var ps = con.prepareStatement("SELECT changed_by, changed_at FROM workspace_listing_history WHERE client_id = ? AND listing_id = ANY (?) "
                    + "ORDER BY id DESC LIMIT 1");
            ps.setObject(1, clientId);
            ps.setArray(2, con.createArrayOf("uuid", ids.toArray()));
            return ps;
        }, (rs, n) -> new LastChange(rs.getObject("changed_by", UUID.class), rs.getObject("changed_at", OffsetDateTime.class).toInstant())).stream()
                .findFirst();
    }

    public record LastChange(UUID changedBy, Instant changedAt) {
    }

    /** Changes the responsible person, guarded by the version. Returns false when the listing is not found or changed meanwhile. */
    public boolean changeOwner(UUID clientId, UUID listingId, UUID ownerAccountId, long expectedVersion, UUID changedBy) {
        return changeOwner(clientId, listingId, ownerAccountId, expectedVersion, changedBy, null);
    }

    /** The same, tying the OWNER entry to the family save it is part of (ADR-069). */
    public boolean changeOwner(UUID clientId, UUID listingId, UUID ownerAccountId, long expectedVersion, UUID changedBy, UUID familySaveId) {
        int changed = jdbc.update("UPDATE workspace_listing SET owner_account_id = ?, version = version + 1, updated_at = ? WHERE id = ? "
                + "AND client_id = ? AND version = ? AND deleted_at IS NULL", ownerAccountId, Timestamp.from(clock.instant()), listingId,
                clientId, expectedVersion);
        if (changed == 1) {
            snapshot(clientId, listingId, ChangeKind.OWNER, changedBy, familySaveId);
        }
        return changed == 1;
    }

    /** How many live listings of the accounts of a project one person is responsible for (the preview of a transfer, ADR-066). */
    public long countOwned(UUID clientId, UUID projectId, UUID ownerAccountId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing l WHERE l.client_id = ? AND l.owner_account_id = ? AND l.deleted_at IS NULL "
                + "AND l.account_id IN (SELECT a.id FROM workspace_account a WHERE a.client_id = l.client_id AND a.project_id = ?)", Long.class,
                clientId, ownerAccountId, projectId);
    }

    /**
     * Gives every live listing of the accounts of a project that one person is responsible for to another (ADR-066), one history entry each, in the
     * caller's transaction. Returns how many moved. The versions grow, so an editor that was open on one of them is told it changed.
     */
    public int reassign(UUID clientId, UUID projectId, UUID from, UUID to, UUID changedBy) {
        List<UUID> moved = jdbc.query("UPDATE workspace_listing l SET owner_account_id = ?, version = version + 1, updated_at = ? WHERE l.client_id = ? "
                + "AND l.owner_account_id = ? AND l.deleted_at IS NULL AND l.account_id IN (SELECT a.id FROM workspace_account a "
                + "WHERE a.client_id = l.client_id AND a.project_id = ?) RETURNING l.id", (rs, n) -> rs.getObject(1, UUID.class), to,
                Timestamp.from(clock.instant()), clientId, from, projectId);
        for (int at = 0; at < moved.size(); at += 1000) {
            UUID[] chunk = moved.subList(at, Math.min(moved.size(), at + 1000)).toArray(UUID[]::new);
            jdbc.update("INSERT INTO workspace_listing_history (client_id, listing_id, version, change_kind, data, fields, status, owner_account_id, "
                    + "changed_by, changed_at, design_text) SELECT client_id, id, version, 'OWNER', data, fields, status, owner_account_id, ?, ?, design_text FROM workspace_listing "
                    + "WHERE client_id = ? AND id = ANY (?)", changedBy, Timestamp.from(clock.instant()), clientId, chunk);
        }
        trimHistory(clientId, moved);
        return moved.size();
    }

    /** Soft delete. The row stays, so its history can be exported; only {@code workspace purge} removes it. */
    public boolean softDelete(UUID clientId, UUID listingId, long expectedVersion, UUID changedBy) {
        int changed = jdbc.update("UPDATE workspace_listing SET deleted_at = ?, version = version + 1, updated_at = ? WHERE id = ? "
                + "AND client_id = ? AND version = ? AND deleted_at IS NULL", Timestamp.from(clock.instant()),
                Timestamp.from(clock.instant()), listingId, clientId, expectedVersion);
        if (changed == 1) {
            jdbc.update("INSERT INTO workspace_listing_history (client_id, listing_id, version, change_kind, data, fields, status, "
                    + "owner_account_id, changed_by, changed_at, design_text) SELECT client_id, id, version, 'DELETE', data, fields, status, owner_account_id, ?, ?, design_text "
                    + "FROM workspace_listing WHERE id = ? AND client_id = ?", changedBy, Timestamp.from(clock.instant()), listingId, clientId);
            trimHistory(clientId, List.of(listingId));
        }
        return changed == 1;
    }

    void snapshot(UUID clientId, UUID listingId, ChangeKind kind, UUID changedBy) {
        snapshot(clientId, listingId, kind, changedBy, null);
    }

    /** A history entry of the listing as it is now; with a family save (ADR-069) the entry says which one, without it the statement is the one of before the families. */
    void snapshot(UUID clientId, UUID listingId, ChangeKind kind, UUID changedBy, UUID familySaveId) {
        touched(clientId, null, listingId);
        if (familySaveId != null) {
            jdbc.update("INSERT INTO workspace_listing_history (client_id, listing_id, version, change_kind, data, fields, status, owner_account_id, "
                    + "changed_by, changed_at, family_save_id, design_text) SELECT client_id, id, version, ?, data, fields, status, owner_account_id, ?, ?, ?, design_text "
                    + "FROM workspace_listing WHERE id = ? AND client_id = ?", kind.name(), changedBy, Timestamp.from(clock.instant()), familySaveId,
                    listingId, clientId);
            trimHistory(clientId, List.of(listingId));
            return;
        }
        jdbc.update("INSERT INTO workspace_listing_history (client_id, listing_id, version, change_kind, data, fields, status, owner_account_id, "
                + "changed_by, changed_at, design_text) SELECT client_id, id, version, ?, data, fields, status, owner_account_id, ?, ?, design_text FROM workspace_listing "
                + "WHERE id = ? AND client_id = ?", kind.name(), changedBy, Timestamp.from(clock.instant()), listingId, clientId);
        trimHistory(clientId, List.of(listingId));
    }

    /** {@code ?, ?, ?}: the markers of a short IN list (a handful of project ids), so no array type is needed. */
    public static String placeholders(int count) {
        return String.join(", ", java.util.Collections.nCopies(count, "?"));
    }

    /**
     * Whether a row (alias {@code l}, with its stored result as {@code au} from a left join) is held back by the gate as far as the database knows (ADR-074
     * §4): it has no result, or its result has an error or lacks a trademark part that holds back, and nobody opened the block for this content. A result of
     * older text counts as it is until the listing is audited again. With the gate off nothing is blocked.
     */
    public static String blockedCondition(boolean blockOnError) {
        if (!blockOnError) {
            return "FALSE";
        }
        String holds = java.util.Arrays.stream(com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.TrademarkReason.values())
                .filter(com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.TrademarkReason::holdsBack).map(r -> "'" + r.name() + "'")
                .collect(java.util.stream.Collectors.joining(", "));
        return "(l.discontinued_at IS NULL AND (au.listing_id IS NULL OR au.error_count > 0 OR au.trademark_reason IS NULL OR au.trademark_reason IN (" + holds
                + ")) AND NOT EXISTS (SELECT 1 FROM workspace_status_override ov WHERE ov.client_id = l.client_id AND ov.listing_id = l.id "
                + "AND ov.content_hash = l.content_hash))";
    }

    /** The gate's switch, for the list's check "blocked" that the dashboards link to. */
    private boolean blockOnError = true;

    @org.springframework.beans.factory.annotation.Value("${listing-guard.workspace.block-on-error:true}")
    void setBlockOnError(boolean block) {
        this.blockOnError = block;
    }

    /** The FROM and WHERE of a list and its arguments: the one place the filters of the list are turned into SQL. */
    record Filtered(String from, List<Object> args) {
    }

    Filtered filtered(UUID clientId, ListingFilter filter, String check) {
        StringBuilder where = new StringBuilder("l.client_id = ? AND l.deleted_at IS NULL");
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        if (filter.accountId() != null) {
            where.append(" AND l.account_id = ?");
            args.add(filter.accountId());
        }
        if (filter.projectIds() != null) {
            // ADR-066: the projects the reader may see (or chose); an empty set matches nothing
            if (filter.projectIds().isEmpty()) {
                where.append(" AND FALSE");
            } else {
                where.append(" AND a.project_id IN (").append(placeholders(filter.projectIds().size())).append(')');
                args.addAll(filter.projectIds());
            }
        }
        if (filter.marketplace() != null) {
            where.append(" AND a.marketplace = ?");
            args.add(filter.marketplace().name());
        }
        if (filter.status() != null) {
            where.append(" AND l.status = ?");
            args.add(filter.status().name());
        }
        if (filter.noOwner()) {
            where.append(" AND l.owner_account_id IS NULL");
        } else if (filter.owner() != null) {
            where.append(" AND l.owner_account_id = ?");
            args.add(filter.owner());
        }
        String query = filter.query() == null ? "" : filter.query().strip();
        if (!query.isEmpty()) {
            where.append(" AND (l.sku ILIKE ? ESCAPE '\\' OR l.title ILIKE ? ESCAPE '\\')");
            String like = "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            args.add(like);
            args.add(like);
        }
        String join = "";
        if (check != null) {
            join = " LEFT JOIN workspace_listing_audit au ON au.listing_id = l.id AND au.client_id = l.client_id";
            if ("BLOCKED".equals(check)) {
                where.append(" AND ").append(blockedCondition(blockOnError));
            } else if ("NONE".equals(check)) {
                where.append(" AND au.listing_id IS NULL");
            } else {
                where.append(" AND au.state = ?");
                args.add(check);
            }
        }
        String from = " FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id" + join
                + " WHERE " + where;
        return new Filtered(from, args);
    }

    /**
     * The first listings whose SKU or title holds {@code query}, for the quick search of the console (ADR-075): the filter of the list, so the same rows and no
     * others, without a count. The exact SKU comes first, then the parents (a parent SKU is the SKU of its parent row), then the SKU.
     */
    public List<ListingSummary> quickFind(UUID clientId, java.util.Set<UUID> projectIds, String query, int limit) {
        Filtered filtered = filtered(clientId, new ListingFilter(null, null, null, null, false, query, projectIds), null);
        List<Object> args = new ArrayList<>(filtered.args());
        args.add(query.strip());
        args.add(limit);
        return jdbc.query("SELECT l.id, l.account_id, a.name AS account_name, a.marketplace, l.sku, l.parent_sku, l.role, l.title, l.status, l.owner_account_id, "
                + "l.updated_at" + filtered.from() + " ORDER BY (lower(l.sku) = lower(?)) DESC, (l.role = 'PARENT') DESC, l.sku, l.id LIMIT ?",
                (rs, n) -> new ListingSummary(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class),
                        rs.getString("account_name"), Marketplace.valueOf(rs.getString("marketplace")), rs.getString("sku"),
                        rs.getString("parent_sku"), ListingRole.valueOf(rs.getString("role")), rs.getString("title"),
                        ListingStatus.valueOf(rs.getString("status")), rs.getObject("owner_account_id", UUID.class),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()), args.toArray());
    }

    /**
     * One page of the list. Children follow their parent: the order is the family (the parent SKU, else the SKU), the parent row first,
     * then the SKU. {@code query} matches a part of the SKU or the title, ignoring case.
     */
    public Page<ListingSummary> list(UUID clientId, ListingFilter filter, int page) {
        return list(clientId, filter, page, null);
    }

    /**
     * The same, filtered by the state of the latest background audit (ADR-061): {@code CLEAN}, {@code WARNING}, {@code ERROR}, {@code NEW_RISK},
     * {@code INCOMPLETE} or {@code NONE} (never audited); null for no filter, which is the statement of before the audit existed.
     */
    public Page<ListingSummary> list(UUID clientId, ListingFilter filter, int page, String check) {
        Filtered filtered = filtered(clientId, filter, check);
        String from = filtered.from();
        List<Object> args = filtered.args();
        long total = jdbc.queryForObject("SELECT COUNT(*)" + from, Long.class, args.toArray());
        int safePage = Math.max(0, page);
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(PAGE_SIZE);
        pageArgs.add((long) safePage * PAGE_SIZE);
        List<ListingSummary> items = jdbc.query("SELECT l.id, l.account_id, a.name AS account_name, a.marketplace, l.sku, l.parent_sku, l.role, "
                + "l.title, l.status, l.owner_account_id, l.updated_at" + from
                + " ORDER BY a.marketplace, lower(a.name), a.id, COALESCE(l.parent_sku, l.sku), (l.parent_sku IS NOT NULL), l.sku LIMIT ? OFFSET ?",
                (rs, n) -> new ListingSummary(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class),
                        rs.getString("account_name"), Marketplace.valueOf(rs.getString("marketplace")), rs.getString("sku"),
                        rs.getString("parent_sku"), ListingRole.valueOf(rs.getString("role")), rs.getString("title"),
                        ListingStatus.valueOf(rs.getString("status")), rs.getObject("owner_account_id", UUID.class),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()), pageArgs.toArray());
        return new Page<>(items, total, safePage, PAGE_SIZE);
    }

    /** A listing next to another in the order of the list: enough to link to it. */
    public record Neighbor(UUID id, String sku, String title) {
    }

    /** The listing before and the one after, in the order and under the filter of a list; null at either end. */
    public record Neighbors(Neighbor previous, Neighbor next) {
    }

    /** A listing of a {@link Window}; {@code auditState} is the state of its last audit as stored, null for a listing never audited. */
    public record WindowRow(UUID id, String sku, String title, boolean child, String auditState) {
    }

    /** The listings around one, in the order of the list: {@code before} and {@code after} in that order, and whether there are more on either side. */
    public record Window(List<WindowRow> before, WindowRow current, List<WindowRow> after, boolean moreBefore, boolean moreAfter) {
    }

    /**
     * The listings around {@code current} in the order of {@link #list} (ADR-081 §2.2), found by the key of the order as {@link #neighbors} finds the two
     * next ones: at most {@code size} on each side, in one statement. With {@code familyRoot} only the rows of that set of the account are read (the parent
     * of the set and its children). {@code current} is there even when it does not match the filter.
     */
    public Window window(UUID clientId, ListingFilter filter, String check, Listing current, SellerAccount account, String familyRoot, int size) {
        Filtered filtered = filtered(clientId, filter, check);
        String key = "(a.marketplace, lower(a.name), a.id, COALESCE(l.parent_sku, l.sku), (l.parent_sku IS NOT NULL), l.sku)";
        String ascending = "a.marketplace, lower(a.name), a.id, COALESCE(l.parent_sku, l.sku), (l.parent_sku IS NOT NULL), l.sku";
        String descending = "a.marketplace DESC, lower(a.name) DESC, a.id DESC, COALESCE(l.parent_sku, l.sku) DESC, (l.parent_sku IS NOT NULL) DESC, l.sku DESC";
        String columns = " l.id, l.sku, l.title, (l.parent_sku IS NOT NULL) AS child, (SELECT au.state FROM workspace_listing_audit au WHERE au.listing_id = l.id AND au.client_id = l.client_id) AS audit_state";
        String family = familyRoot == null ? "" : " AND COALESCE(l.parent_sku, l.sku) = ?";
        String at = " AND " + key + " %s (?, lower(?), ?::uuid, ?, ?::boolean, ?)";
        String before = "(SELECT 'P' AS dir, row_number() OVER (ORDER BY " + descending + ") AS n," + columns + filtered.from() + family
                + String.format(at, "<") + " ORDER BY " + descending + " LIMIT ?)";
        String after = "(SELECT 'N' AS dir, row_number() OVER (ORDER BY " + ascending + ") AS n," + columns + filtered.from() + family
                + String.format(at, ">") + " ORDER BY " + ascending + " LIMIT ?)";
        String sql = "SELECT * FROM (" + before + " UNION ALL " + after + " UNION ALL (SELECT 'C' AS dir, 1 AS n," + columns
                + " FROM workspace_listing l WHERE l.client_id = ? AND l.id = ?)) w ORDER BY dir, n";
        List<Object> args = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            args.addAll(filtered.args());
            if (familyRoot != null) {
                args.add(familyRoot);
            }
            args.add(account.marketplace().name());
            args.add(account.name());
            args.add(account.id());
            args.add(current.parentSku() != null ? current.parentSku() : current.sku());
            args.add(current.parentSku() != null);
            args.add(current.sku());
            // one more than shown, to know whether there are more
            args.add(size + 1);
        }
        args.add(clientId);
        args.add(current.id());
        List<WindowRow> earlier = new ArrayList<>();
        List<WindowRow> later = new ArrayList<>();
        WindowRow[] here = new WindowRow[1];
        jdbc.query(sql, rs -> {
            WindowRow row = new WindowRow(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("title"), rs.getBoolean("child"),
                    rs.getString("audit_state"));
            switch (rs.getString("dir")) {
                case "P" -> earlier.add(row);
                case "N" -> later.add(row);
                default -> here[0] = row;
            }
        }, args.toArray());
        List<WindowRow> shown = new ArrayList<>(earlier.subList(0, Math.min(size, earlier.size())));
        java.util.Collections.reverse(shown);
        return new Window(shown, here[0], List.copyOf(later.subList(0, Math.min(size, later.size()))), earlier.size() > size, later.size() > size);
    }

    /**
     * The listings next to {@code current} in the list a person opened (ADR-068 §6): the same filter and the same order as {@link #list}, found by the key of
     * the order (marketplace, account, family, parent first, SKU) and not by counting rows, so a link stays right while the list changes. One statement for
     * both ends. {@code current} must be a live listing of {@code account}; it need not match the filter (a listing opened from a list it has since left
     * still has neighbours).
     */
    public Neighbors neighbors(UUID clientId, ListingFilter filter, String check, Listing current, SellerAccount account) {
        Filtered filtered = filtered(clientId, filter, check);
        String key = "(a.marketplace, lower(a.name), a.id, COALESCE(l.parent_sku, l.sku), (l.parent_sku IS NOT NULL), l.sku)";
        String ascending = "a.marketplace, lower(a.name), a.id, COALESCE(l.parent_sku, l.sku), (l.parent_sku IS NOT NULL), l.sku";
        String descending = "a.marketplace DESC, lower(a.name) DESC, a.id DESC, COALESCE(l.parent_sku, l.sku) DESC, (l.parent_sku IS NOT NULL) DESC, l.sku DESC";
        String at = " AND " + key + " %s (?, lower(?), ?::uuid, ?, ?::boolean, ?)";
        String sql = "(SELECT 'P' AS dir, l.id, l.sku, l.title" + filtered.from() + String.format(at, "<") + " ORDER BY " + descending + " LIMIT 1) UNION ALL "
                + "(SELECT 'N' AS dir, l.id, l.sku, l.title" + filtered.from() + String.format(at, ">") + " ORDER BY " + ascending + " LIMIT 1)";
        List<Object> args = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            args.addAll(filtered.args());
            args.add(account.marketplace().name());
            args.add(account.name());
            args.add(account.id());
            args.add(current.parentSku() != null ? current.parentSku() : current.sku());
            args.add(current.parentSku() != null);
            args.add(current.sku());
        }
        Neighbor[] ends = new Neighbor[2];
        jdbc.query(sql, rs -> {
            Neighbor neighbor = new Neighbor(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("title"));
            ends["P".equals(rs.getString("dir")) ? 0 : 1] = neighbor;
        }, args.toArray());
        return new Neighbors(ends[0], ends[1]);
    }

    /** The children of a parent SKU in an account, by SKU. */
    public List<ListingSummary> children(UUID clientId, UUID accountId, String parentSku) {
        return jdbc.query("SELECT l.id, l.account_id, a.name AS account_name, a.marketplace, l.sku, l.parent_sku, l.role, l.title, l.status, "
                + "l.owner_account_id, l.updated_at FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE l.client_id = ? AND l.account_id = ? AND l.parent_sku = ? AND l.deleted_at IS NULL ORDER BY l.sku",
                (rs, n) -> new ListingSummary(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class),
                        rs.getString("account_name"), Marketplace.valueOf(rs.getString("marketplace")), rs.getString("sku"),
                        rs.getString("parent_sku"), ListingRole.valueOf(rs.getString("role")), rs.getString("title"),
                        ListingStatus.valueOf(rs.getString("status")), rs.getObject("owner_account_id", UUID.class),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()), clientId, accountId, parentSku);
    }

    // ---------------------------------------------------------------- Amazon product families (ADR-069)

    /**
     * The key of the family a row of the list belongs to: for an Amazon account the parent SKU of the row, or its own SKU when it has no parent (a parent, or a
     * listing that is a family of one); for an Etsy shop its own SKU (an Etsy listing is one SKU with its choices inside, never a family).
     */
    private static final String FAMILY_KEY = "CASE WHEN a.marketplace = 'AMAZON' THEN COALESCE(l.parent_sku, l.sku) ELSE l.sku END";

    /** A row of the list by family: the account and the key (the parent SKU, or the SKU of a listing that stands alone). */
    public record FamilyHead(UUID accountId, String accountName, Marketplace marketplace, String key) {

        /** The key that tells one family of the page from another. */
        public String id() {
            return accountId + "|" + key;
        }
    }

    /**
     * One page of the list with a row for each family (ADR-069 §3). A family is on the page when any of its members matches the filter (a child found by its SKU
     * or its title brings its family), in the order of the list by listing, so a family is where its parent was. The count is of families.
     */
    public Page<FamilyHead> familyHeads(UUID clientId, ListingFilter filter, int page, String check) {
        Filtered filtered = filtered(clientId, filter, check);
        String from = filtered.from();
        List<Object> args = filtered.args();
        int safePage = Math.max(0, page);
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(PAGE_SIZE);
        pageArgs.add((long) safePage * PAGE_SIZE);
        // the count of families comes with the page (a window over the grouped rows), so the listings are read and grouped once, not twice
        long[] total = {-1};
        List<FamilyHead> items = jdbc.query("SELECT a.id AS account_id, a.name AS account_name, a.marketplace, " + FAMILY_KEY + " AS fam, COUNT(*) OVER () AS total" + from
                + " GROUP BY a.id, a.name, a.marketplace, " + FAMILY_KEY + " ORDER BY a.marketplace, lower(a.name), a.id, " + FAMILY_KEY + " LIMIT ? OFFSET ?",
                (rs, n) -> {
                    total[0] = rs.getLong("total");
                    return new FamilyHead(rs.getObject("account_id", UUID.class), rs.getString("account_name"), Marketplace.valueOf(rs.getString("marketplace")),
                            rs.getString("fam"));
                }, pageArgs.toArray());
        if (items.isEmpty()) {
            // a page past the end (or no family at all) has no row to carry the count
            total[0] = safePage == 0 ? 0 : jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT 1" + from + " GROUP BY a.id, " + FAMILY_KEY + ") families", Long.class,
                    args.toArray());
        }
        return new Page<>(items, total[0], safePage, PAGE_SIZE);
    }

    /**
     * What a row of the list says of a family. {@code parentId} is null when no live listing has the SKU {@code key} (the children are orphans); {@code title},
     * {@code status} and {@code owner} are the parent's (the family's: one source of truth) and null for an orphan family. {@code states} counts the members by the
     * state of their latest audit ({@code CLEAN}, {@code WARNING}, {@code ERROR}, {@code NEW_RISK}, {@code INCOMPLETE}, {@code NONE} for none yet).
     */
    public record FamilyAggregate(UUID accountId, String key, int children, UUID parentId, UUID firstChildId, String title, ListingStatus status, UUID owner,
                                  Instant updatedAt, Map<String, Integer> states) {

        public boolean orphan() {
            return parentId == null && children > 0;
        }

        /** The listing the page of the family hangs on: the parent, or for an orphan family the first child by SKU. */
        public UUID rootId() {
            return parentId != null ? parentId : firstChildId;
        }
    }

    /** The families of a page, by {@link FamilyHead#id()}: every member counts, whether the filter matched it or not. One statement. */
    public Map<String, FamilyAggregate> familyAggregates(UUID clientId, Collection<FamilyHead> heads) {
        Map<String, FamilyAggregate> found = new HashMap<>();
        if (heads.isEmpty()) {
            return found;
        }
        UUID[] accountIds = heads.stream().map(FamilyHead::accountId).toArray(UUID[]::new);
        String[] keys = heads.stream().map(FamilyHead::key).toArray(String[]::new);
        jdbc.query("SELECT k.account_id, k.fam, count(*) FILTER (WHERE l.sku <> k.fam) AS children, "
                + "(array_agg(l.id) FILTER (WHERE l.sku = k.fam))[1] AS parent_id, "
                + "(array_agg(l.id ORDER BY l.sku) FILTER (WHERE l.sku <> k.fam))[1] AS first_child_id, "
                + "(array_agg(l.title) FILTER (WHERE l.sku = k.fam))[1] AS title, (array_agg(l.status) FILTER (WHERE l.sku = k.fam))[1] AS status, "
                + "(array_agg(l.owner_account_id) FILTER (WHERE l.sku = k.fam))[1] AS owner, max(l.updated_at) AS updated, "
                + "count(*) FILTER (WHERE au.state = 'CLEAN') AS clean, count(*) FILTER (WHERE au.state = 'WARNING') AS warning, "
                + "count(*) FILTER (WHERE au.state = 'ERROR') AS error, count(*) FILTER (WHERE au.state = 'NEW_RISK') AS new_risk, "
                + "count(*) FILTER (WHERE au.state = 'INCOMPLETE') AS incomplete, count(*) FILTER (WHERE au.listing_id IS NULL) AS none "
                + "FROM unnest(?::uuid[], ?::text[]) AS k(account_id, fam) "
                + "JOIN workspace_account a ON a.id = k.account_id AND a.client_id = ? "
                + "JOIN workspace_listing l ON l.client_id = a.client_id AND l.account_id = a.id AND l.deleted_at IS NULL "
                + "AND (l.sku = k.fam OR (a.marketplace = 'AMAZON' AND l.parent_sku = k.fam)) "
                + "LEFT JOIN workspace_listing_audit au ON au.listing_id = l.id AND au.client_id = l.client_id GROUP BY k.account_id, k.fam",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    Map<String, Integer> states = new java.util.LinkedHashMap<>();
                    for (String state : List.of("clean", "warning", "error", "new_risk", "incomplete", "none")) {
                        states.put(state.toUpperCase(java.util.Locale.ROOT), rs.getInt(state));
                    }
                    String status = rs.getString("status");
                    OffsetDateTime updated = rs.getObject("updated", OffsetDateTime.class);
                    FamilyAggregate aggregate = new FamilyAggregate(rs.getObject("account_id", UUID.class), rs.getString("fam"), rs.getInt("children"),
                            rs.getObject("parent_id", UUID.class), rs.getObject("first_child_id", UUID.class), rs.getString("title"),
                            status == null ? null : ListingStatus.valueOf(status), rs.getObject("owner", UUID.class), updated == null ? null : updated.toInstant(),
                            states);
                    found.put(aggregate.accountId() + "|" + aggregate.key(), aggregate);
                }, accountIds, keys, clientId);
        return found;
    }

    /** The live listings of a family, whole: the parent first when there is one, then the children by SKU. The account is an Amazon account, or the answer is empty. */
    public List<Listing> familyMembers(UUID clientId, UUID accountId, String parentSku) {
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_listing WHERE client_id = ? AND account_id = ? AND deleted_at IS NULL "
                + "AND (sku = ? OR parent_sku = ?) AND EXISTS (SELECT 1 FROM workspace_account a WHERE a.id = workspace_listing.account_id "
                + "AND a.client_id = workspace_listing.client_id AND a.marketplace = 'AMAZON') ORDER BY (sku = ?) DESC, sku", mapper, clientId, accountId,
                parentSku, parentSku, parentSku);
    }

    /**
     * The key of the family of a live listing of an Amazon account: its parent SKU, or its own SKU when children name it; empty for an Etsy listing and for an
     * Amazon listing that stands alone. One statement.
     */
    public Optional<String> familyKeyOf(UUID clientId, UUID listingId) {
        return jdbc.query("SELECT CASE WHEN l.parent_sku IS NOT NULL THEN l.parent_sku WHEN EXISTS (SELECT 1 FROM workspace_listing c WHERE c.client_id = l.client_id "
                + "AND c.account_id = l.account_id AND c.parent_sku = l.sku AND c.deleted_at IS NULL) THEN l.sku END AS fam FROM workspace_listing l "
                + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id WHERE l.id = ? AND l.client_id = ? AND l.deleted_at IS NULL "
                + "AND a.marketplace = 'AMAZON'", (rs, n) -> rs.getString("fam"), listingId, clientId).stream().filter(java.util.Objects::nonNull).findFirst();
    }

    public long count(UUID clientId, UUID accountId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ? AND account_id = ? AND deleted_at IS NULL",
                Long.class, clientId, accountId);
    }


    // ---------------------------------------------------------------- the editor, the restore and the status (ADR-062)

    /**
     * Writes the new content of one listing (an edit or a restore), guarded by the version the caller read, with its status (a content that
     * changed is no longer "ready"), and records the history entry. Returns false, and writes nothing, when the listing was changed or
     * deleted meanwhile. The caller holds the account's lock and a transaction. The SKU, the account, the template, the owner and the source
     * of a listing never change here.
     */
    public boolean updateContent(UUID clientId, Write write) {
        return updateContent(clientId, write, null);
    }

    /** {@link #updateContent(UUID, Write)}; {@code familySaveId} (ADR-069) ties the history entry to the save of a family it belongs to, null for a save of one listing. */
    public boolean updateContent(UUID clientId, Write write, UUID familySaveId) {
        Listing l = write.state();
        int changed = jdbc.update("UPDATE workspace_listing SET parent_sku = ?, role = ?, title = ?, data = ?::jsonb, fields = ?::jsonb, "
                + "content_hash = ?, status = ?, design_text = ?, version = version + 1, updated_at = ? WHERE id = ? AND client_id = ? AND version = ? "
                + "AND deleted_at IS NULL", l.parentSku(), l.role().name(), l.title(), json.write(l.data()), json.write(l.fields()),
                l.contentHash(), l.status().name(), l.designText(), Timestamp.from(clock.instant()), write.id(), clientId, write.expectedVersion());
        if (changed == 1) {
            snapshot(clientId, write.id(), write.kind(), write.changedBy(), familySaveId);
        }
        return changed == 1;
    }

    /** Changes the status of a listing, guarded by the version, and records a STATUS entry. False when the listing changed or is gone. */
    public boolean changeStatus(UUID clientId, UUID listingId, ListingStatus status, long expectedVersion, UUID changedBy) {
        return changeStatus(clientId, listingId, status, expectedVersion, changedBy, null);
    }

    /** The same, tying the STATUS entry to the family save it is part of (ADR-069). */
    public boolean changeStatus(UUID clientId, UUID listingId, ListingStatus status, long expectedVersion, UUID changedBy, UUID familySaveId) {
        int changed = jdbc.update("UPDATE workspace_listing SET status = ?, version = version + 1, updated_at = ? WHERE id = ? "
                + "AND client_id = ? AND version = ? AND deleted_at IS NULL", status.name(), Timestamp.from(clock.instant()), listingId, clientId,
                expectedVersion);
        if (changed == 1) {
            snapshot(clientId, listingId, ChangeKind.STATUS, changedBy, familySaveId);
        }
        return changed == 1;
    }

    /**
     * The ids of the listings a filter matches, in the order of the list, at most {@code max}; one more than {@code max} is never read, so a
     * caller can tell that the filter holds more (it asks for {@code max + 1} and compares).
     */
    public List<UUID> ids(UUID clientId, ListingFilter filter, int max) {
        Filtered filtered = filtered(clientId, filter, null);
        List<Object> args = new ArrayList<>(filtered.args());
        args.add(max);
        return jdbc.query("SELECT l.id" + filtered.from() + " ORDER BY a.marketplace, lower(a.name), a.id, COALESCE(l.parent_sku, l.sku), "
                + "(l.parent_sku IS NOT NULL), l.sku LIMIT ?", (rs, n) -> rs.getObject("id", UUID.class), args.toArray());
    }

    /**
     * Moves a listing that is ready to export out of the workspace: to EXPORTED (a file or a text was made of it) or to LIVE (an Etsy listing a
     * person posted by hand), stamps {@code exported_at}, bumps the version and records an EXPORT entry in its history (ADR-063 §7). Guarded
     * by the version and by the listing being ready; false when it is neither, or was changed meanwhile. The caller holds a transaction.
     */
    public boolean release(UUID clientId, UUID listingId, ListingStatus to, long expectedVersion, UUID changedBy) {
        Timestamp now = Timestamp.from(clock.instant());
        int changed = jdbc.update("UPDATE workspace_listing SET status = ?, exported_at = ?, exported_hash = content_hash, version = version + 1, "
                + "updated_at = ?, live_status = CASE WHEN ? THEN 'EXPORTED' ELSE live_status END, "
                + "live_status_at = CASE WHEN ? THEN ? ELSE live_status_at END WHERE id = ? "
                + "AND client_id = ? AND version = ? AND status = 'READY_TO_EXPORT' AND deleted_at IS NULL",
                to.name(), now, now, to == ListingStatus.EXPORTED, to == ListingStatus.EXPORTED, now, listingId,
                clientId, expectedVersion);
        if (changed == 1) {
            snapshot(clientId, listingId, ChangeKind.EXPORT, changedBy);
        }
        return changed == 1;
    }

    /**
     * The listings among these that need to be exported again (ADR-064 §4): exported or live, with a content that is not the content they had
     * when they were last exported or posted. A listing in any other status is never in the set: a draft or a ready listing has no export to
     * repeat, and a listing whose export is not known (no {@code exported_hash}) is not guessed.
     */
    public java.util.Set<UUID> needsReexport(UUID clientId, Collection<UUID> ids) {
        java.util.Set<UUID> found = new java.util.HashSet<>();
        List<UUID> all = new ArrayList<>(ids);
        for (int from = 0; from < all.size(); from += 1000) {
            jdbc.query("SELECT id FROM workspace_listing WHERE client_id = ? AND id = ANY (?) AND deleted_at IS NULL "
                    + "AND status IN ('EXPORTED', 'LIVE') AND exported_hash IS NOT NULL AND exported_hash <> content_hash",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.add(rs.getObject("id", UUID.class)), clientId,
                    all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new));
        }
        return found;
    }

    /** When each of these listings was last exported or posted; a listing that never was is absent. */
    public Map<UUID, Instant> exportedAt(UUID clientId, Collection<UUID> ids) {
        Map<UUID, Instant> found = new HashMap<>();
        List<UUID> all = new ArrayList<>(ids);
        for (int from = 0; from < all.size(); from += 1000) {
            jdbc.query("SELECT id, exported_at FROM workspace_listing WHERE client_id = ? AND id = ANY (?) AND exported_at IS NOT NULL",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.put(rs.getObject("id", UUID.class),
                            rs.getObject("exported_at", OffsetDateTime.class).toInstant()), clientId,
                    all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new));
        }
        return found;
    }

    /**
     * Moves a listing that was exported to LIVE (a person says it is on sale), guarded by the version and by the status. Records a STATUS
     * entry. False when the listing is not exported or changed meanwhile.
     */
    public boolean markLive(UUID clientId, UUID listingId, long expectedVersion, UUID changedBy) {
        int changed = jdbc.update("UPDATE workspace_listing SET status = 'LIVE', version = version + 1, updated_at = ? WHERE id = ? "
                + "AND client_id = ? AND version = ? AND status = 'EXPORTED' AND deleted_at IS NULL", Timestamp.from(clock.instant()),
                listingId, clientId, expectedVersion);
        if (changed == 1) {
            snapshot(clientId, listingId, ChangeKind.STATUS, changedBy);
        }
        return changed == 1;
    }

    /** The Amazon Custom rows of an account for these SKUs, by SKU. A SKU without a row is absent. */
    public Map<String, CustomizationRow> customizationRows(UUID clientId, UUID accountId, Collection<String> skus) {
        Map<String, CustomizationRow> found = new HashMap<>();
        List<String> all = new ArrayList<>(skus);
        for (int from = 0; from < all.size(); from += 1000) {
            jdbc.query("SELECT sku, template_id, data::text AS data FROM workspace_customization WHERE client_id = ? AND account_id = ? "
                    + "AND sku = ANY (?)", (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.put(rs.getString("sku"),
                    new CustomizationRow(rs.getString("sku"), rs.getObject("template_id", UUID.class), json.stringMap(rs.getString("data")))),
                    clientId, accountId, all.subList(from, Math.min(all.size(), from + 1000)).toArray(String[]::new));
        }
        return found;
    }

    /** One Amazon Custom row: its SKU, the template version it was read with and its cells by column key. */
    public record CustomizationRow(String sku, UUID templateId, Map<String, String> data) {
    }

    /** The live listings of the client with these ids, by id. A listing of another client is simply absent. */
    public Map<UUID, Listing> findMany(UUID clientId, Collection<UUID> ids) {
        Map<UUID, Listing> found = new HashMap<>();
        List<UUID> all = new ArrayList<>(ids);
        for (int from = 0; from < all.size(); from += 1000) {
            UUID[] chunk = all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new);
            jdbc.query("SELECT " + COLUMNS + " FROM workspace_listing WHERE client_id = ? AND id = ANY (?) AND deleted_at IS NULL",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                        Listing listing = mapper.mapRow(rs, 0);
                        found.put(listing.id(), listing);
                    }, clientId, chunk);
        }
        return found;
    }

    /** The live children of a parent SKU of an account, whole, by SKU. */
    public List<Listing> childrenWhole(UUID clientId, UUID accountId, String parentSku) {
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_listing WHERE client_id = ? AND account_id = ? AND parent_sku = ? "
                + "AND deleted_at IS NULL ORDER BY sku", mapper, clientId, accountId, parentSku);
    }

    /** One kept version of a listing, whole. */
    public record HistorySnapshot(long version, ChangeKind kind, Map<String, String> data, com.fasterxml.jackson.databind.JsonNode fields,
                                  ListingStatus status, UUID ownerAccountId, UUID changedBy, Instant changedAt, String designText) {
    }

    public Optional<HistorySnapshot> historyEntry(UUID clientId, UUID listingId, long version) {
        return jdbc.query("SELECT version, change_kind, data::text AS data, fields::text AS fields, status, owner_account_id, changed_by, "
                + "changed_at, design_text FROM workspace_listing_history WHERE client_id = ? AND listing_id = ? AND version = ? ORDER BY id DESC LIMIT 1",
                (rs, n) -> new HistorySnapshot(rs.getLong("version"), ChangeKind.valueOf(rs.getString("change_kind")),
                        json.stringMap(rs.getString("data")), json.tree(rs.getString("fields")), ListingStatus.valueOf(rs.getString("status")),
                        rs.getObject("owner_account_id", UUID.class), rs.getObject("changed_by", UUID.class),
                        rs.getObject("changed_at", OffsetDateTime.class).toInstant(), rs.getString("design_text")), clientId, listingId, version).stream().findFirst();
    }

    /** A kept version of a listing: its number, what changed it and its columns. */
    public record Past(long version, ChangeKind kind, Map<String, String> data, String designText) {
    }

    /**
     * The kept versions (the history keeps the newest {@code history-keep}) of these listings, newest first, by listing id. One statement for all of them: a screen that
     * compares each listing with the version it was exported in (ADR-070 §5) reads them once.
     */
    public Map<UUID, List<Past>> pasts(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, List<Past>> found = new HashMap<>();
        List<UUID> all = new ArrayList<>(listingIds);
        for (int from = 0; from < all.size(); from += 1000) {
            jdbc.query("SELECT listing_id, version, change_kind, data::text AS data, design_text FROM workspace_listing_history WHERE client_id = ? AND listing_id = ANY (?) "
                    + "ORDER BY listing_id, id DESC", (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.computeIfAbsent(rs.getObject("listing_id", UUID.class),
                    k -> new ArrayList<>()).add(new Past(rs.getLong("version"), ChangeKind.valueOf(rs.getString("change_kind")), json.stringMap(rs.getString("data")), rs.getString("design_text"))),
                    clientId, all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new));
        }
        return found;
    }

    /** The kinds of change that put content into a listing from inside the workspace rather than from a sheet. */
    static final List<String> WORKSPACE_KINDS = List.of("EDIT", "NEW", "CLONE", "RESTORE");

    /** What the last change made inside the workspace to a listing was, and when. */
    public record Edited(ChangeKind kind, Instant at) {
    }

    /**
     * Of these listings, those that were edited, created, cloned or restored in the workspace after their latest import (ADR-062 §8): their
     * latest history entry of such a kind is newer than their latest IMPORT entry, or they have no IMPORT entry at all. A listing whose only
     * later changes are of the responsible person or the status is not in the answer.
     */
    public Map<UUID, Edited> editedSinceImport(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, Edited> found = new HashMap<>();
        List<UUID> all = new ArrayList<>(listingIds);
        for (int from = 0; from < all.size(); from += 1000) {
            UUID[] chunk = all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new);
            jdbc.query("SELECT DISTINCT ON (h.listing_id) h.listing_id, h.change_kind, h.changed_at FROM workspace_listing_history h "
                    + "WHERE h.client_id = ? AND h.listing_id = ANY (?) AND h.change_kind = ANY (?) AND h.id > COALESCE((SELECT MAX(i.id) "
                    + "FROM workspace_listing_history i WHERE i.listing_id = h.listing_id AND i.client_id = h.client_id AND i.change_kind = 'IMPORT'), 0) "
                    + "ORDER BY h.listing_id, h.id DESC", (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.put(
                    rs.getObject("listing_id", UUID.class), new Edited(ChangeKind.valueOf(rs.getString("change_kind")),
                            rs.getObject("changed_at", OffsetDateTime.class).toInstant())), clientId, chunk, WORKSPACE_KINDS.toArray(String[]::new));
        }
        return found;
    }

    /** A listing of the account whose title is this one, apart from one listing (the one being looked at). */
    public record TitleMatch(UUID id, String sku) {
    }

    /** The other live listings of the account whose title equals {@code title} ignoring case and the blanks at both ends; at most 5. */
    public List<TitleMatch> sameTitle(UUID clientId, UUID accountId, UUID except, String title) {
        String clean = title == null ? "" : title.strip();
        if (clean.isEmpty()) {
            return List.of();
        }
        String like = clean.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return jdbc.query("SELECT id, sku FROM workspace_listing WHERE client_id = ? AND account_id = ? AND deleted_at IS NULL AND id <> ? "
                + "AND btrim(title) ILIKE ? ESCAPE '\\' ORDER BY sku LIMIT 5", (rs, n) -> new TitleMatch(rs.getObject("id", UUID.class),
                rs.getString("sku")), clientId, accountId, except, like);
    }

    /** How many live listings the client has with these ids, so a selection can say how many it lost. */
    public int countLive(UUID clientId, Collection<UUID> ids) {
        return findMany(clientId, ids).size();
    }

    // ---------------------------------------------------------------- Amazon Custom rows

    public enum Outcome {
        NEW, UPDATED, UNCHANGED
    }

    /** What an Amazon Custom row of the account with this SKU holds now. */
    public record CustomizationState(UUID id, String contentHash, long version) {
    }

    public Map<String, CustomizationState> customizations(UUID clientId, UUID accountId, Collection<String> skus) {
        Map<String, CustomizationState> found = new HashMap<>();
        List<String> all = new ArrayList<>(skus);
        for (int from = 0; from < all.size(); from += 1000) {
            jdbc.query("SELECT id, sku, content_hash, version FROM workspace_customization WHERE client_id = ? AND account_id = ? "
                    + "AND sku = ANY (?)", rs -> {
                found.put(rs.getString("sku"), new CustomizationState(rs.getObject("id", UUID.class), rs.getString("content_hash"),
                        rs.getLong("version")));
            }, clientId, accountId, all.subList(from, Math.min(all.size(), from + 1000)).toArray(String[]::new));
        }
        return found;
    }

    /** A row of an Amazon Custom sheet to write. */
    public record CustomizationWrite(String sku, UUID templateId, Map<String, String> data, String contentHash, CustomizationState current) {
    }

    public void writeCustomizations(UUID clientId, UUID accountId, List<CustomizationWrite> writes) {
        Timestamp now = Timestamp.from(clock.instant());
        List<CustomizationWrite> inserts = writes.stream().filter(w -> w.current() == null).toList();
        List<CustomizationWrite> updates = writes.stream().filter(w -> w.current() != null).toList();
        jdbc.batchUpdate("INSERT INTO workspace_customization (id, client_id, account_id, template_id, sku, data, content_hash, version, "
                + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, 0, ?, ?)", inserts, 500, (ps, w) -> {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, clientId);
            ps.setObject(3, accountId);
            ps.setObject(4, w.templateId());
            ps.setString(5, w.sku());
            ps.setString(6, json.write(w.data()));
            ps.setString(7, w.contentHash());
            ps.setTimestamp(8, now);
            ps.setTimestamp(9, now);
        });
        jdbc.batchUpdate("UPDATE workspace_customization SET template_id = ?, data = ?::jsonb, content_hash = ?, version = version + 1, "
                + "updated_at = ? WHERE id = ? AND client_id = ?", updates, 500, (ps, w) -> {
            ps.setObject(1, w.templateId());
            ps.setString(2, json.write(w.data()));
            ps.setString(3, w.contentHash());
            ps.setTimestamp(4, now);
            ps.setObject(5, w.current().id());
            ps.setObject(6, clientId);
        });
    }

    /** One Amazon Custom row joined to its listing, when the account has a listing with that SKU. */
    public record CustomizationView(String sku, UUID templateId, Map<String, String> data, UUID listingId) {
    }

    public Optional<CustomizationView> customization(UUID clientId, UUID accountId, String sku) {
        return jdbc.query("SELECT c.sku, c.template_id, c.data::text AS data, l.id AS listing_id FROM workspace_customization c "
                + "LEFT JOIN workspace_listing l ON l.account_id = c.account_id AND l.client_id = c.client_id AND l.sku = c.sku AND l.deleted_at IS NULL "
                + "WHERE c.client_id = ? AND c.account_id = ? AND c.sku = ?", (rs, n) -> new CustomizationView(rs.getString("sku"),
                rs.getObject("template_id", UUID.class), json.stringMap(rs.getString("data")), rs.getObject("listing_id", UUID.class)),
                clientId, accountId, sku).stream().findFirst();
    }

    /** The Amazon Custom rows of the account that no live listing has the SKU of. */
    public long unlinkedCustomizations(UUID clientId, UUID accountId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_customization c WHERE c.client_id = ? AND c.account_id = ? AND NOT EXISTS "
                + "(SELECT 1 FROM workspace_listing l WHERE l.account_id = c.account_id AND l.client_id = c.client_id AND l.sku = c.sku "
                + "AND l.deleted_at IS NULL)", Long.class, clientId, accountId);
    }

    public long countCustomizations(UUID clientId, UUID accountId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_customization WHERE client_id = ? AND account_id = ?", Long.class, clientId,
                accountId);
    }

    // ---------------------------------------------------------------- added, stopped and exported again (V67, ADR-070)

    /** The marks of a listing that say what has not been exported yet: when it was added to a set, when it was stopped, and what its last export was. */
    public record Marks(UUID id, Instant addedAt, Instant discontinuedAt, Instant exportedAt, String exportedHash, String contentHash, ListingStatus status) {
    }

    /** The marks of these listings, by id; a listing of another client or a deleted one is absent. */
    public Map<UUID, Marks> marks(UUID clientId, Collection<UUID> ids) {
        Map<UUID, Marks> found = new HashMap<>();
        List<UUID> all = new ArrayList<>(ids);
        for (int from = 0; from < all.size(); from += 1000) {
            jdbc.query("SELECT id, added_at, discontinued_at, exported_at, exported_hash, content_hash, status FROM workspace_listing WHERE client_id = ? "
                    + "AND id = ANY (?) AND deleted_at IS NULL", (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.put(rs.getObject("id", UUID.class),
                    new Marks(rs.getObject("id", UUID.class), instant(rs.getObject("added_at", OffsetDateTime.class)),
                            instant(rs.getObject("discontinued_at", OffsetDateTime.class)), instant(rs.getObject("exported_at", OffsetDateTime.class)),
                            rs.getString("exported_hash"), rs.getString("content_hash"), ListingStatus.valueOf(rs.getString("status")))), clientId,
                    all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new));
        }
        return found;
    }

    /** Marks listings that were just written as children added to a set that exists, and ties their first history entry to the save of the family. The caller holds the transaction. */
    public void markAdded(UUID clientId, Collection<UUID> ids, UUID familySaveId) {
        if (ids.isEmpty()) {
            return;
        }
        UUID[] array = ids.toArray(UUID[]::new);
        jdbc.update("UPDATE workspace_listing SET added_at = ? WHERE client_id = ? AND id = ANY (?)", Timestamp.from(clock.instant()), clientId, array);
        if (familySaveId != null) {
            jdbc.update("UPDATE workspace_listing_history SET family_save_id = ? WHERE client_id = ? AND listing_id = ANY (?) AND family_save_id IS NULL",
                    familySaveId, clientId, array);
        }
    }

    /**
     * Rows a file of their set left behind in a reviewed project (ADR-072 §5). One that was never exported is new to the marketplace once the rest of its set has
     * gone, and ADR-070 counts a new row by {@code added_at}: stamps it where there is none. A row that was exported, or is stopped, is left as it is. No version
     * and no history entry, since the row itself did not change. The caller holds the transaction.
     */
    public void markHeldBack(UUID clientId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.update("UPDATE workspace_listing SET added_at = ? WHERE client_id = ? AND id = ANY (?) AND added_at IS NULL AND exported_hash IS NULL "
                + "AND discontinued_at IS NULL AND deleted_at IS NULL", Timestamp.from(clock.instant()), clientId, ids.toArray(UUID[]::new));
    }

    /**
     * Stops a listing (a child of a set that is not sold any more), or takes the stop back: sets or clears {@code discontinued_at}, guarded by the version, with a STATUS
     * entry in its history. The listing is never deleted. False when it changed meanwhile or is gone.
     */
    public boolean stop(UUID clientId, UUID listingId, boolean stopped, long expectedVersion, UUID changedBy, UUID familySaveId) {
        int changed = jdbc.update("UPDATE workspace_listing SET discontinued_at = ?, version = version + 1, updated_at = ? WHERE id = ? AND client_id = ? "
                + "AND version = ? AND deleted_at IS NULL", stopped ? Timestamp.from(clock.instant()) : null, Timestamp.from(clock.instant()), listingId, clientId,
                expectedVersion);
        if (changed == 1) {
            snapshot(clientId, listingId, ChangeKind.STATUS, changedBy, familySaveId);
        }
        return changed == 1;
    }

    /**
     * A listing leaves the workspace in a file of a whole set (ADR-070 §4): a listing that is "ready to export" moves to {@code to} like {@link #release}; one that is
     * exported or live keeps its status and gets the time and the hash of this export, so what has not been exported yet is counted from here. Guarded by the version;
     * stamps {@code exported_at}, bumps the version and records an EXPORT entry. False when it is none of the three statuses or changed meanwhile.
     */
    public boolean exportRow(UUID clientId, UUID listingId, ListingStatus to, long expectedVersion, UUID changedBy) {
        Timestamp now = Timestamp.from(clock.instant());
        int changed = jdbc.update("UPDATE workspace_listing SET status = CASE WHEN status = 'READY_TO_EXPORT' THEN ? ELSE status END, exported_at = ?, "
                + "exported_hash = content_hash, version = version + 1, updated_at = ?, live_status = 'EXPORTED', live_status_at = ? "
                + "WHERE id = ? AND client_id = ? AND version = ? AND status IN ('READY_TO_EXPORT', 'EXPORTED', 'LIVE') AND deleted_at IS NULL",
                to.name(), now, now, now, listingId, clientId, expectedVersion);
        if (changed == 1) {
            snapshot(clientId, listingId, ChangeKind.EXPORT, changedBy);
        }
        return changed == 1;
    }

    /**
     * An approved row leaves the workspace in a file or a text (ADR-072 §5): the time and the hash of this export, whatever its status (the status of its set is moved by
     * the review). With {@code approvedOnly} only while its content is the content that was approved; a stopped child that leaves as a row to delete carries nothing to
     * approve. Guarded by the version; records an EXPORT entry. False when it is not approved or changed meanwhile.
     */
    public boolean exportApproved(UUID clientId, UUID listingId, boolean approvedOnly, long expectedVersion, UUID changedBy) {
        return exportApproved(clientId, listingId, approvedOnly, expectedVersion, changedBy, true);
    }

    boolean exportApproved(UUID clientId, UUID listingId, boolean approvedOnly, long expectedVersion, UUID changedBy, boolean fileExport) {
        Timestamp now = Timestamp.from(clock.instant());
        int changed = jdbc.update("UPDATE workspace_listing SET exported_at = ?, exported_hash = content_hash, version = version + 1, updated_at = ?, "
                + "live_status = CASE WHEN ? THEN 'EXPORTED' ELSE live_status END, live_status_at = CASE WHEN ? THEN ? ELSE live_status_at END "
                + "WHERE id = ? AND client_id = ? AND version = ? AND deleted_at IS NULL" + (approvedOnly ? " AND approved_hash = content_hash" : ""),
                now, now, fileExport, fileExport, now, listingId, clientId, expectedVersion);
        if (changed == 1) {
            snapshot(clientId, listingId, ChangeKind.EXPORT, changedBy);
        }
        return changed == 1;
    }

    /**
     * A listing left in a file that asks the marketplace to take it off: a new version and an EXPORT entry in its history. The status, the
     * content and what is known of the last export stay as they are, since nobody has said the marketplace did it. Guarded by the version.
     */
    boolean recordRemoval(UUID clientId, UUID listingId, long expectedVersion, UUID changedBy) {
        int changed = jdbc.update("UPDATE workspace_listing SET version = version + 1, updated_at = ? WHERE id = ? AND client_id = ? AND version = ? "
                + "AND deleted_at IS NULL", Timestamp.from(clock.instant()), listingId, clientId, expectedVersion);
        if (changed == 1) {
            snapshot(clientId, listingId, ChangeKind.EXPORT, changedBy);
        }
        return changed == 1;
    }

    /** Saves manually entered marketplace metadata while the caller holds the account lock. */
    boolean updateMarketplaceState(Listing listing, String itemId, String storeName, LiveStatus status, UUID changedBy) {
        Timestamp now = Timestamp.from(clock.instant());
        String value = status == null ? null : status.name();
        int changed = jdbc.update("UPDATE workspace_listing SET marketplace_item_id = ?, store_account_name = ?, "
                + "live_status_at = CASE WHEN ?::text IS NULL THEN NULL WHEN live_status IS DISTINCT FROM ? THEN ? ELSE live_status_at END, "
                + "live_status = ?, version = version + 1, updated_at = ? "
                + "WHERE id = ? AND client_id = ? AND account_id = ? AND version = ? AND deleted_at IS NULL",
                itemId, storeName, value, value, now, value, now, listing.id(), listing.clientId(), listing.accountId(), listing.version());
        if (changed == 1) {
            snapshot(listing.clientId(), listing.id(), ChangeKind.EDIT, changedBy);
        }
        return changed == 1;
    }

    /** Takes the lock that serializes the writes of one seller account until the transaction ends (ADR-059). */
    public void lockAccount(UUID accountId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {
        }, "workspace:" + accountId);
    }
}
