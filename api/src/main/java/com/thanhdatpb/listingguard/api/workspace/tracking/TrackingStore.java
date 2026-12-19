package com.thanhdatpb.listingguard.api.workspace.tracking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** What the tracking import keeps: the maps a project confirmed, and the tracking fields of a listing (V98). Everything is scoped to the client. */
@Repository
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class TrackingStore {

    /** The maps of a project: header key to target name, sheet value to status name, sheet value to live state name ({@code ""}: skip). */
    public record Maps(Map<String, String> columns, Map<String, String> statuses, Map<String, String> lives) {

        public static final Maps EMPTY = new Maps(Map.of(), Map.of(), Map.of());
    }

    /** The tracking fields of one listing; each may be null. */
    public record Fields(String designRef, String note, LocalDate postedOn) {

        public static final Fields EMPTY = new Fields(null, null, null);
    }

    private static final UUID NO_PROJECT = new UUID(0, 0);

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;

    public TrackingStore(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
    }

    public Maps maps(UUID clientId, UUID projectId) {
        return jdbc.query("SELECT columns::text, status_values::text, live_values::text FROM workspace_tracking_map "
                        + "WHERE client_id = ? AND project_key = ?", (rs, n) -> new Maps(read(rs.getString(1)), read(rs.getString(2)), read(rs.getString(3))),
                clientId, projectId == null ? NO_PROJECT : projectId).stream().findFirst().orElse(Maps.EMPTY);
    }

    /** Adds what was confirmed now to what was kept: a column or a value a later sheet does not have is not forgotten. */
    public void remember(UUID clientId, UUID projectId, Maps confirmed, UUID by) {
        Maps kept = maps(clientId, projectId);
        jdbc.update("INSERT INTO workspace_tracking_map (client_id, project_key, columns, status_values, live_values, updated_by, updated_at) "
                        + "VALUES (?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?) ON CONFLICT (client_id, project_key) DO UPDATE SET "
                        + "columns = EXCLUDED.columns, status_values = EXCLUDED.status_values, live_values = EXCLUDED.live_values, "
                        + "updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at",
                clientId, projectId == null ? NO_PROJECT : projectId, write(merged(kept.columns(), confirmed.columns())),
                write(merged(kept.statuses(), confirmed.statuses())), write(merged(kept.lives(), confirmed.lives())), by,
                Timestamp.from(clock.instant()));
    }

    public Map<UUID, Fields> fields(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, Fields> found = new HashMap<>();
        List<UUID> all = new ArrayList<>(listingIds);
        for (int from = 0; from < all.size(); from += 1000) {
            jdbc.query("SELECT id, design_ref, tracking_note, posted_on FROM workspace_listing WHERE client_id = ? AND id = ANY (?) "
                            + "AND (design_ref IS NOT NULL OR tracking_note IS NOT NULL OR posted_on IS NOT NULL)",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.put(rs.getObject("id", UUID.class),
                            new Fields(rs.getString("design_ref"), rs.getString("tracking_note"),
                                    rs.getDate("posted_on") == null ? null : rs.getDate("posted_on").toLocalDate())),
                    clientId, all.subList(from, Math.min(all.size(), from + 1000)).toArray(UUID[]::new));
        }
        return found;
    }

    /** The tracking fields of one row of a listing page. */
    public record RowFields(UUID listingId, String sku, Fields fields) {
    }

    /** The rows of the set of {@code familySku} (the SKU itself for a listing that stands alone) that have any tracking field. */
    public List<RowFields> family(UUID clientId, UUID accountId, String familySku) {
        return jdbc.query("SELECT id, sku, design_ref, tracking_note, posted_on FROM workspace_listing WHERE client_id = ? AND account_id = ? "
                        + "AND deleted_at IS NULL AND COALESCE(parent_sku, sku) = ? "
                        + "AND (design_ref IS NOT NULL OR tracking_note IS NOT NULL OR posted_on IS NOT NULL) ORDER BY sku LIMIT 500",
                (rs, n) -> new RowFields(rs.getObject("id", UUID.class), rs.getString("sku"), new Fields(rs.getString("design_ref"),
                        rs.getString("tracking_note"), rs.getDate("posted_on") == null ? null : rs.getDate("posted_on").toLocalDate())),
                clientId, accountId, familySku);
    }

    /** One write of the tracking fields; a null leaves what the listing has. */
    public record Change(UUID listingId, String liveStatus, Fields fields) {
    }

    public void write(UUID clientId, List<Change> changes) {
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.batchUpdate("UPDATE workspace_listing SET design_ref = COALESCE(?, design_ref), tracking_note = COALESCE(?, tracking_note), "
                + "posted_on = COALESCE(?, posted_on), live_status_at = CASE WHEN ?::text IS NULL OR live_status IS NOT DISTINCT FROM ? "
                + "THEN live_status_at ELSE ? END, live_status = COALESCE(?, live_status) WHERE id = ? AND client_id = ?", changes, 500, (ps, c) -> {
            ps.setString(1, c.fields().designRef());
            ps.setString(2, c.fields().note());
            ps.setDate(3, c.fields().postedOn() == null ? null : Date.valueOf(c.fields().postedOn()));
            ps.setString(4, c.liveStatus());
            ps.setString(5, c.liveStatus());
            ps.setTimestamp(6, now);
            ps.setString(7, c.liveStatus());
            ps.setObject(8, c.listingId());
            ps.setObject(9, clientId);
        });
    }

    /** A person of the client, as a sheet may name one: by e-mail address or by display name (which may be null). */
    public record Person(UUID id, String email, String displayName) {
    }

    public List<Person> people(UUID clientId) {
        return jdbc.query("SELECT id, email, display_name FROM account WHERE client_id = ?",
                (rs, n) -> new Person(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("display_name")), clientId);
    }

    private static Map<String, String> merged(Map<String, String> kept, Map<String, String> now) {
        Map<String, String> all = new LinkedHashMap<>(kept);
        all.putAll(now);
        return all;
    }

    private Map<String, String> read(String json) {
        try {
            return mapper.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The kept map cannot be read.", e);
        }
    }

    private String write(Map<String, String> map) {
        try {
            return mapper.writeValueAsString(map);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The map cannot be written.", e);
        }
    }
}
