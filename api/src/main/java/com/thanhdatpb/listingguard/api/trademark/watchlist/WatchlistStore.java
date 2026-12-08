package com.thanhdatpb.listingguard.api.trademark.watchlist;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Reads and writes client watchlists (ADR-031, V38). Every statement is scoped by {@code client_id}. {@link #lock} and
 * {@link #replace} must run in the caller's transaction.
 */
@Component
public class WatchlistStore {

    /** The list's header: its revision and its last change. */
    public record Header(long revision, Instant updatedAt, String updatedBy) {
    }

    /** One stored entry. {@code matchType} is {@code WORD_BOUNDARY} or {@code SUBSTRING} (FP-1, V85). */
    public record StoredEntry(UUID id, String mark, List<String> aliases, List<Integer> niceClasses, String serialNumber,
                              String note, List<String> safeContexts, String matchType, boolean enabled, String addedBy,
                              Instant addedAt, String updatedBy, Instant updatedAt) {

        public StoredEntry {
            aliases = List.copyOf(aliases);
            niceClasses = List.copyOf(niceClasses);
            safeContexts = safeContexts == null ? List.of() : List.copyOf(safeContexts);
            matchType = matchType == null ? "WORD_BOUNDARY" : matchType;
        }
    }

    private final JdbcTemplate jdbc;

    public WatchlistStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Header> header(UUID clientId) {
        return jdbc.query("SELECT revision, updated_at, updated_by FROM trademark_watchlist WHERE client_id = ?",
                rs -> rs.next() ? Optional.of(new Header(rs.getLong("revision"), instant(rs, "updated_at"),
                        rs.getString("updated_by"))) : Optional.<Header>empty(), clientId);
    }

    /** Every entry of the client's list, in its order. */
    public List<StoredEntry> entries(UUID clientId) {
        return jdbc.query("""
                SELECT id, mark, aliases, nice_classes, serial_number, note, safe_contexts, match_type, enabled, added_by,
                    added_at, updated_by, updated_at
                FROM trademark_watchlist_entry WHERE client_id = ? ORDER BY position""", (rs, i) -> entry(rs), clientId);
    }

    /** The enabled entries only, for a scan. */
    public List<StoredEntry> enabledEntries(UUID clientId) {
        return jdbc.query("""
                SELECT id, mark, aliases, nice_classes, serial_number, note, safe_contexts, match_type, enabled, added_by,
                    added_at, updated_by, updated_at
                FROM trademark_watchlist_entry WHERE client_id = ? AND enabled ORDER BY position""", (rs, i) -> entry(rs),
                clientId);
    }

    /**
     * Holds the client's row lock until the transaction ends, so two changes of one list are applied one after the other.
     * The same lock {@code ClientProvisioning} takes for keys: a short write, never held across a request.
     *
     * @return the current revision, 0 when the client has never had a list
     */
    public long lock(UUID clientId) {
        jdbc.query("SELECT id FROM client WHERE id = ? FOR UPDATE", rs -> null, clientId);
        return header(clientId).map(Header::revision).orElse(0L);
    }

    /** Replaces every entry and sets the header to {@code revision}. */
    public void replace(UUID clientId, long revision, String actor, Instant now, List<StoredEntry> entries) {
        jdbc.update("""
                INSERT INTO trademark_watchlist (client_id, revision, updated_at, updated_by) VALUES (?, ?, ?, ?)
                ON CONFLICT (client_id) DO UPDATE SET revision = EXCLUDED.revision, updated_at = EXCLUDED.updated_at,
                    updated_by = EXCLUDED.updated_by""", clientId, revision, Timestamp.from(now), actor);
        jdbc.update("DELETE FROM trademark_watchlist_entry WHERE client_id = ?", clientId);
        if (entries.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
                INSERT INTO trademark_watchlist_entry (id, client_id, position, mark, aliases, nice_classes, serial_number, note,
                    safe_contexts, match_type, enabled, added_by, added_at, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                StoredEntry entry = entries.get(i);
                ps.setObject(1, entry.id());
                ps.setObject(2, clientId);
                ps.setInt(3, i);
                ps.setString(4, entry.mark());
                ps.setArray(5, ps.getConnection().createArrayOf("text", entry.aliases().toArray()));
                ps.setArray(6, ps.getConnection().createArrayOf("integer", entry.niceClasses().toArray()));
                ps.setString(7, entry.serialNumber());
                ps.setString(8, entry.note());
                ps.setArray(9, ps.getConnection().createArrayOf("text", entry.safeContexts().toArray()));
                ps.setString(10, entry.matchType());
                ps.setBoolean(11, entry.enabled());
                ps.setString(12, entry.addedBy());
                ps.setTimestamp(13, Timestamp.from(entry.addedAt()));
                ps.setString(14, entry.updatedBy());
                ps.setTimestamp(15, Timestamp.from(entry.updatedAt()));
            }

            @Override
            public int getBatchSize() {
                return entries.size();
            }
        });
    }

    private static StoredEntry entry(ResultSet rs) throws SQLException {
        return new StoredEntry(rs.getObject("id", UUID.class), rs.getString("mark"), strings(rs.getArray("aliases")),
                integers(rs.getArray("nice_classes")), rs.getString("serial_number"), rs.getString("note"),
                strings(rs.getArray("safe_contexts")), rs.getString("match_type"),
                rs.getBoolean("enabled"), rs.getString("added_by"), instant(rs, "added_at"), rs.getString("updated_by"),
                instant(rs, "updated_at"));
    }

    /**
     * One row of the safe-context history (FP-1, V85): who changed the entry's safe contexts or match type, when, and the
     * reason, which the caller has checked is not blank. {@code projectId} is null for the client's own list. The caller
     * runs it in the transaction of the replacement.
     */
    public static void recordHistory(JdbcTemplate jdbc, UUID clientId, UUID projectId, UUID entryId, String actor, Instant now,
                                     String reason, List<String> safeContexts, String matchType) {
        jdbc.update("""
                INSERT INTO trademark_watchlist_entry_history
                    (client_id, project_id, entry_id, changed_by, changed_at, reason, safe_contexts, match_type)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                ps -> {
                    ps.setObject(1, clientId);
                    ps.setObject(2, projectId);
                    ps.setObject(3, entryId);
                    ps.setString(4, actor);
                    ps.setTimestamp(5, Timestamp.from(now));
                    ps.setString(6, reason);
                    ps.setArray(7, ps.getConnection().createArrayOf("text", safeContexts.toArray()));
                    ps.setString(8, matchType);
                });
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static List<String> strings(Array array) throws SQLException {
        List<String> values = new ArrayList<>();
        for (Object value : (Object[]) array.getArray()) {
            values.add((String) value);
        }
        return values;
    }

    private static List<Integer> integers(Array array) throws SQLException {
        List<Integer> values = new ArrayList<>();
        for (Object value : (Object[]) array.getArray()) {
            values.add(((Number) value).intValue());
        }
        return values;
    }

    /** The client's own list as a {@link WatchlistBacking}. */
    public WatchlistBacking of(UUID clientId) {
        WatchlistStore store = this;
        return new WatchlistBacking() {
            @Override
            public Optional<Header> header() {
                return store.header(clientId);
            }

            @Override
            public List<StoredEntry> entries() {
                return store.entries(clientId);
            }

            @Override
            public List<StoredEntry> enabledEntries() {
                return store.enabledEntries(clientId);
            }

            @Override
            public long lock() {
                return store.lock(clientId);
            }

            @Override
            public void replace(long revision, String actor, Instant now, List<StoredEntry> entries) {
                store.replace(clientId, revision, actor, now, entries);
            }

            @Override
            public void recordSafeContextHistory(UUID entryId, String actor, Instant now, String reason,
                                                 List<String> safeContexts, String matchType) {
                WatchlistStore.recordHistory(store.jdbc, clientId, null, entryId, actor, now, reason, safeContexts,
                        matchType);
            }
        };
    }
}
