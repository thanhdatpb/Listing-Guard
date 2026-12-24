package com.thanhdatpb.listingguard.api.workspace.project;

import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistBacking;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistStore;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistStore.Header;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistStore.StoredEntry;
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
 * The watchlist of a project (ADR-066, V63): the same shape and the same rules as the client's list ({@code WatchlistStore}), in
 * {@code workspace_project_watchlist}. Every statement carries {@code client_id} and {@code project_id}, so a project of another client is not found.
 */
@Component
@ProjectsEnabled
public class ProjectWatchlistStore implements WatchlistBacking.Projects {

    private final JdbcTemplate jdbc;

    public ProjectWatchlistStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Whether the client's own list or the one of any of its projects holds a mark that is looked for. */
    public boolean inUse(UUID clientId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM trademark_watchlist_entry WHERE client_id = ? AND enabled) "
                + "OR EXISTS (SELECT 1 FROM workspace_project_watchlist_entry WHERE client_id = ? AND enabled)", Boolean.class, clientId, clientId));
    }

    @Override
    public WatchlistBacking of(UUID clientId, UUID projectId) {
        return new WatchlistBacking() {
            @Override
            public Optional<Header> header() {
                return jdbc.query("SELECT revision, updated_at, updated_by FROM workspace_project_watchlist WHERE client_id = ? AND project_id = ?",
                        rs -> rs.next() ? Optional.of(new Header(rs.getLong("revision"), instant(rs, "updated_at"), rs.getString("updated_by")))
                                : Optional.<Header>empty(), clientId, projectId);
            }

            @Override
            public List<StoredEntry> entries() {
                return jdbc.query(SELECT + " WHERE client_id = ? AND project_id = ? ORDER BY position", (rs, i) -> entry(rs), clientId, projectId);
            }

            @Override
            public List<StoredEntry> enabledEntries() {
                return jdbc.query(SELECT + " WHERE client_id = ? AND project_id = ? AND enabled ORDER BY position", (rs, i) -> entry(rs), clientId,
                        projectId);
            }

            @Override
            public long lock() {
                // the project's row: a short write, never held across a request; two edits of one list run one after the other
                jdbc.query("SELECT id FROM workspace_project WHERE id = ? AND client_id = ? FOR UPDATE", rs -> null, projectId, clientId);
                return header().map(Header::revision).orElse(0L);
            }

            @Override
            public void replace(long revision, String actor, Instant now, List<StoredEntry> entries) {
                jdbc.update("INSERT INTO workspace_project_watchlist (client_id, project_id, revision, updated_at, updated_by) VALUES (?, ?, ?, ?, ?) "
                        + "ON CONFLICT (project_id) DO UPDATE SET revision = EXCLUDED.revision, updated_at = EXCLUDED.updated_at, "
                        + "updated_by = EXCLUDED.updated_by", clientId, projectId, revision, Timestamp.from(now), actor);
                jdbc.update("DELETE FROM workspace_project_watchlist_entry WHERE client_id = ? AND project_id = ?", clientId, projectId);
                if (entries.isEmpty()) {
                    return;
                }
                jdbc.batchUpdate("INSERT INTO workspace_project_watchlist_entry (id, client_id, project_id, position, mark, aliases, nice_classes, "
                        + "serial_number, note, safe_contexts, match_type, enabled, added_by, added_at, updated_by, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        new BatchPreparedStatementSetter() {
                            @Override
                            public void setValues(PreparedStatement ps, int i) throws SQLException {
                                StoredEntry entry = entries.get(i);
                                ps.setObject(1, entry.id());
                                ps.setObject(2, clientId);
                                ps.setObject(3, projectId);
                                ps.setInt(4, i);
                                ps.setString(5, entry.mark());
                                ps.setArray(6, ps.getConnection().createArrayOf("text", entry.aliases().toArray()));
                                ps.setArray(7, ps.getConnection().createArrayOf("integer", entry.niceClasses().toArray()));
                                ps.setString(8, entry.serialNumber());
                                ps.setString(9, entry.note());
                                ps.setArray(10, ps.getConnection().createArrayOf("text", entry.safeContexts().toArray()));
                                ps.setString(11, entry.matchType());
                                ps.setBoolean(12, entry.enabled());
                                ps.setString(13, entry.addedBy());
                                ps.setTimestamp(14, Timestamp.from(entry.addedAt()));
                                ps.setString(15, entry.updatedBy());
                                ps.setTimestamp(16, Timestamp.from(entry.updatedAt()));
                            }

                            @Override
                            public int getBatchSize() {
                                return entries.size();
                            }
                        });
            }

            @Override
            public void recordSafeContextHistory(UUID entryId, String actor, Instant now, String reason,
                                                 List<String> safeContexts, String matchType) {
                WatchlistStore.recordHistory(jdbc, clientId, projectId, entryId, actor, now, reason, safeContexts,
                        matchType);
            }
        };
    }

    private static final String SELECT = "SELECT id, mark, aliases, nice_classes, serial_number, note, safe_contexts, match_type, "
            + "enabled, added_by, added_at, updated_by, updated_at FROM workspace_project_watchlist_entry";

    private static StoredEntry entry(ResultSet rs) throws SQLException {
        return new StoredEntry(rs.getObject("id", UUID.class), rs.getString("mark"), strings(rs.getArray("aliases")), integers(rs.getArray("nice_classes")),
                rs.getString("serial_number"), rs.getString("note"), strings(rs.getArray("safe_contexts")), rs.getString("match_type"),
                rs.getBoolean("enabled"), rs.getString("added_by"), instant(rs, "added_at"),
                rs.getString("updated_by"), instant(rs, "updated_at"));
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
}
