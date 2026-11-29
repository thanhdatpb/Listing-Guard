package com.thanhdatpb.listingguard.api.workspace.requirements;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Coverage;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Event;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Row;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Snapshot;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Source;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Status;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Level;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.ListSource;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.MatchedBy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The statements of the template requirements (ADR-071, V68). Every one starts from {@code client_id = ?}: a template of another client has no requirements here.
 * No statement reads a listing's text; a reason is the words of the person who wrote it. The writes are meant to run inside the transaction of the service.
 */
@Repository
@TemplateRequirementsEnabled
public class TemplateRequirementStore {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() { };

    private static final String ROW_COLUMNS = "column_key, column_index, level, source, raw_text, file_level, matched_by, definition_sheet, applies_to_parent, "
            + "valid_values::text AS valid_values, values_source, values_sheet, reason, needs_confirm, carried_from, updated_by, updated_at";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;

    public TemplateRequirementStore(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    private static Instant at(ResultSet rs, String column) throws SQLException {
        OffsetDateTime time = rs.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write JSON.", e);
        }
    }

    private List<String> strings(String text) {
        if (text == null) {
            return List.of();
        }
        try {
            return mapper.readValue(text, STRINGS);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A stored JSON document cannot be read.", e);
        }
    }

    private static Level level(String text) {
        return text == null ? null : Level.valueOf(text);
    }

    // ------------------------------------------------------------------ reading

    /** The version of the requirements of each of these templates; a template without a set is absent. */
    public Map<UUID, Integer> versions(UUID clientId, Collection<UUID> templateIds) {
        Map<UUID, Integer> versions = new LinkedHashMap<>();
        if (templateIds.isEmpty()) {
            return versions;
        }
        jdbc.query("SELECT template_id, version FROM workspace_template_requirement_set WHERE client_id = ? AND template_id = ANY (?)", ps -> {
            ps.setObject(1, clientId);
            ps.setArray(2, ps.getConnection().createArrayOf("uuid", templateIds.toArray()));
        }, rs -> {
            versions.put(rs.getObject("template_id", UUID.class), rs.getInt("version"));
        });
        return versions;
    }

    public Optional<Snapshot> snapshot(UUID clientId, UUID templateId) {
        List<Snapshot> sets = jdbc.query("SELECT version, status, read_at, definition_sheet, valid_values_sheet, column_count, with_level, unmatched, unknown, "
                + "with_list, definition_names, unmatched_names::text AS unmatched_names, unreadable_lists::text AS unreadable_lists, updated_at, updated_by "
                + "FROM workspace_template_requirement_set WHERE client_id = ? AND template_id = ?", (rs, n) -> new Snapshot(templateId, rs.getInt("version"),
                new Coverage(Status.valueOf(rs.getString("status")), rs.getInt("column_count"), rs.getInt("with_level"), rs.getInt("unmatched"),
                        rs.getInt("unknown"), rs.getInt("with_list"), rs.getString("definition_sheet"), rs.getString("valid_values_sheet"),
                        rs.getInt("definition_names"), strings(rs.getString("unmatched_names")), strings(rs.getString("unreadable_lists")), at(rs, "read_at")),
                Map.of(), at(rs, "updated_at"), rs.getObject("updated_by", UUID.class)), clientId, templateId);
        if (sets.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Row> rows = new LinkedHashMap<>();
        for (Row row : jdbc.query("SELECT " + ROW_COLUMNS + " FROM workspace_template_requirement WHERE client_id = ? AND template_id = ? ORDER BY column_index",
                (rs, n) -> row(rs), clientId, templateId)) {
            rows.put(row.columnKey(), row);
        }
        Snapshot set = sets.get(0);
        // the people who marked a column by hand, by name, for the sentences that say who (one statement, only when there is a mark)
        Map<UUID, String> people = new LinkedHashMap<>();
        List<UUID> markers = rows.values().stream().filter(Row::manual).map(Row::updatedBy).filter(java.util.Objects::nonNull).distinct().toList();
        if (!markers.isEmpty()) {
            jdbc.query("SELECT id, email FROM account WHERE client_id = ? AND id = ANY (?)", ps -> {
                ps.setObject(1, clientId);
                ps.setArray(2, ps.getConnection().createArrayOf("uuid", markers.toArray()));
            }, rs -> {
                people.put(rs.getObject("id", UUID.class), rs.getString("email"));
            });
        }
        return Optional.of(new Snapshot(templateId, set.version(), set.coverage(), rows, set.updatedAt(), set.updatedBy(), people));
    }

    private Row row(ResultSet rs) throws SQLException {
        String values = rs.getString("valid_values");
        return new Row(rs.getString("column_key"), rs.getInt("column_index"), level(rs.getString("level")), Source.valueOf(rs.getString("source")),
                rs.getString("raw_text"), level(rs.getString("file_level")), rs.getString("matched_by") == null ? null : MatchedBy.valueOf(rs.getString("matched_by")),
                rs.getString("definition_sheet"), rs.getBoolean("applies_to_parent"), values == null ? null : strings(values),
                rs.getString("values_source") == null ? null : ListSource.valueOf(rs.getString("values_source")), rs.getString("values_sheet"),
                rs.getString("reason"), rs.getBoolean("needs_confirm"), (Integer) rs.getObject("carried_from"), rs.getObject("updated_by", UUID.class),
                at(rs, "updated_at"));
    }

    /** The newest events of a template's requirements, newest first. */
    public List<Event> events(UUID clientId, UUID templateId, int limit) {
        return jdbc.query("SELECT id, kind, column_key, level_from, level_to, reason, requirement_version, by_account, at FROM workspace_template_requirement_event "
                + "WHERE client_id = ? AND template_id = ? ORDER BY id DESC LIMIT ?", (rs, n) -> new Event(rs.getLong("id"), rs.getString("kind"),
                rs.getString("column_key"), level(rs.getString("level_from")), level(rs.getString("level_to")), rs.getString("reason"),
                rs.getInt("requirement_version"), rs.getObject("by_account", UUID.class), at(rs, "at")), clientId, templateId, limit);
    }

    /** The number of live listings of a template: the ones an audit of its requirements will look at again. */
    public int listingCount(UUID clientId, UUID templateId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ? AND template_id = ? AND deleted_at IS NULL", Integer.class,
                clientId, templateId);
        return count == null ? 0 : count;
    }

    /** The ids of the live listings of a template, for the audit that follows a change of its requirements. */
    public List<UUID> listingIds(UUID clientId, UUID templateId) {
        return jdbc.queryForList("SELECT id FROM workspace_listing WHERE client_id = ? AND template_id = ? AND deleted_at IS NULL ORDER BY id", UUID.class,
                clientId, templateId);
    }

    /** The ids of the Amazon bulk templates of a client, by account and version. */
    public List<UUID> amazonTemplateIds(UUID clientId) {
        return jdbc.queryForList("SELECT id FROM workspace_template WHERE client_id = ? AND kind = 'AMAZON_BULK' ORDER BY account_id, version", UUID.class, clientId);
    }

    /** The marks a template version carries that are waiting for a person to confirm them, and the ones that were dropped on the way (events of kind DROP). */
    public int pendingConfirmations(UUID clientId, UUID templateId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM workspace_template_requirement WHERE client_id = ? AND template_id = ? AND needs_confirm",
                Integer.class, clientId, templateId);
        return count == null ? 0 : count;
    }

    // ------------------------------------------------------------------ writing

    /** Writes the set of a template (a new one at version 1, or the next version of the one it has) and returns the version. */
    public int saveSet(UUID clientId, UUID templateId, Coverage coverage, UUID by) {
        Integer current = jdbc.query("SELECT version FROM workspace_template_requirement_set WHERE client_id = ? AND template_id = ? FOR UPDATE",
                rs -> rs.next() ? rs.getInt(1) : null, clientId, templateId);
        int version = current == null ? 1 : current + 1;
        if (current == null) {
            jdbc.update("INSERT INTO workspace_template_requirement_set (template_id, client_id, version, status, read_at, definition_sheet, valid_values_sheet, "
                    + "column_count, with_level, unmatched, unknown, with_list, definition_names, unmatched_names, unreadable_lists, updated_at, updated_by) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?)", templateId, clientId, version, coverage.status().name(), now(),
                    coverage.definitionSheet(), coverage.validValuesSheet(), coverage.columns(), coverage.withLevel(), coverage.unmatched(), coverage.unknown(),
                    coverage.withList(), coverage.definitionNames(), json(coverage.unmatchedNames()), json(coverage.unreadableLists()), now(), by);
        } else {
            jdbc.update("UPDATE workspace_template_requirement_set SET version = ?, status = ?, read_at = ?, definition_sheet = ?, valid_values_sheet = ?, "
                    + "column_count = ?, with_level = ?, unmatched = ?, unknown = ?, with_list = ?, definition_names = ?, unmatched_names = ?::jsonb, "
                    + "unreadable_lists = ?::jsonb, updated_at = ?, updated_by = ? WHERE template_id = ? AND client_id = ?", version, coverage.status().name(),
                    now(), coverage.definitionSheet(), coverage.validValuesSheet(), coverage.columns(), coverage.withLevel(), coverage.unmatched(),
                    coverage.unknown(), coverage.withList(), coverage.definitionNames(), json(coverage.unmatchedNames()), json(coverage.unreadableLists()),
                    now(), by, templateId, clientId);
        }
        return version;
    }

    /** Moves the version of a set up by one (a manual mark changes what the audit says without a new reading) and returns it. */
    public int bump(UUID clientId, UUID templateId, UUID by) {
        Integer version = jdbc.queryForObject("UPDATE workspace_template_requirement_set SET version = version + 1, updated_at = ?, updated_by = ? "
                + "WHERE template_id = ? AND client_id = ? RETURNING version", Integer.class, now(), by, templateId, clientId);
        return version == null ? 0 : version;
    }

    public void deleteRows(UUID clientId, UUID templateId) {
        jdbc.update("DELETE FROM workspace_template_requirement WHERE client_id = ? AND template_id = ?", clientId, templateId);
    }

    public void deleteRow(UUID clientId, UUID templateId, String columnKey) {
        jdbc.update("DELETE FROM workspace_template_requirement WHERE client_id = ? AND template_id = ? AND column_key = ?", clientId, templateId, columnKey);
    }

    public void putRow(UUID clientId, UUID templateId, Row row) {
        jdbc.update("INSERT INTO workspace_template_requirement (template_id, client_id, column_key, column_index, level, source, raw_text, file_level, "
                + "matched_by, definition_sheet, applies_to_parent, valid_values, values_source, values_sheet, reason, needs_confirm, carried_from, updated_by, "
                + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT (template_id, column_key) DO UPDATE SET column_index = EXCLUDED.column_index, level = EXCLUDED.level, source = EXCLUDED.source, "
                + "raw_text = EXCLUDED.raw_text, file_level = EXCLUDED.file_level, matched_by = EXCLUDED.matched_by, definition_sheet = EXCLUDED.definition_sheet, "
                + "applies_to_parent = EXCLUDED.applies_to_parent, valid_values = EXCLUDED.valid_values, values_source = EXCLUDED.values_source, "
                + "values_sheet = EXCLUDED.values_sheet, reason = EXCLUDED.reason, needs_confirm = EXCLUDED.needs_confirm, carried_from = EXCLUDED.carried_from, "
                + "updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at", templateId, clientId, row.columnKey(), row.columnIndex(),
                row.level() == null ? null : row.level().name(), row.source().name(), row.rawText(), row.fileLevel() == null ? null : row.fileLevel().name(),
                row.matchedBy() == null ? null : row.matchedBy().name(), row.definitionSheet(), row.appliesToParent(),
                row.validValues() == null ? null : json(row.validValues()), row.valuesSource() == null ? null : row.valuesSource().name(), row.valuesSheet(),
                row.reason(), row.needsConfirm(), row.carriedFrom(), row.updatedBy(), Timestamp.from(row.updatedAt() == null ? clock.instant() : row.updatedAt()));
    }

    public void confirm(UUID clientId, UUID templateId, String columnKey) {
        jdbc.update("UPDATE workspace_template_requirement SET needs_confirm = FALSE WHERE client_id = ? AND template_id = ? AND column_key = ?", clientId,
                templateId, columnKey);
    }

    public void event(UUID clientId, UUID templateId, String kind, String columnKey, Level from, Level to, String reason, int version, UUID by) {
        jdbc.update("INSERT INTO workspace_template_requirement_event (client_id, template_id, column_key, kind, level_from, level_to, reason, "
                + "requirement_version, by_account, at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", clientId, templateId, columnKey, kind,
                from == null ? null : from.name(), to == null ? null : to.name(), reason, version, by, now());
    }
}
