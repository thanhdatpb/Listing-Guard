package com.thanhdatpb.listingguard.api.workspace.feed;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The hints a leader writes for an error code of Amazon (ADR-101), shown beside the raw message of a Processing Report row or of an ads results row. A hint is for
 * the whole client or for one project. A lead of a project writes the hints of that project; the hints of the whole client are an ADMIN's (or the OWNER's).
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class ErrorHints {

    public enum Scope {
        FLAT_FILE_REPORT, ADS_RESULTS
    }

    /** {@code projectId} null: the whole client. {@code contains} null: every message of the code. */
    public record Hint(long id, UUID projectId, Scope scope, String code, String contains, String text, UUID author, Instant updatedAt) {
    }

    public static final int CODE_MAX = 255;
    public static final int CONTAINS_MAX = 500;
    public static final int TEXT_MAX = 2000;

    private final JdbcTemplate jdbc;
    private final WorkspaceAccess access;

    public ErrorHints(JdbcTemplate jdbc, WorkspaceAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    /** The hints of one kind of the client, by code. */
    public List<Hint> load(UUID clientId, Scope scope) {
        return jdbc.query("SELECT id, project_id, scope, error_code, message_contains, hint, author, updated_at FROM workspace_error_hint "
                        + "WHERE client_id = ? AND scope = ? ORDER BY lower(error_code), id",
                (rs, n) -> new Hint(rs.getLong(1), rs.getObject(2, UUID.class), Scope.valueOf(rs.getString(3)), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getObject(7, UUID.class), rs.getObject(8, OffsetDateTime.class).toInstant()), clientId, scope.name());
    }

    /**
     * The one hint for a row, or null: the code is equal (case ignored) and the message holds the text the hint asks for. A hint of the project wins over one of the
     * client, then the longer asked text, then the newer one.
     */
    public static String pick(List<Hint> hints, UUID projectId, String code, String message) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String wanted = code.strip();
        String words = message == null ? "" : message.toLowerCase(Locale.ROOT);
        return hints.stream()
                .filter(h -> h.code().equalsIgnoreCase(wanted))
                .filter(h -> h.projectId() == null || h.projectId().equals(projectId))
                .filter(h -> h.contains() == null || words.contains(h.contains().toLowerCase(Locale.ROOT)))
                .max(Comparator.<Hint>comparingInt(h -> h.projectId() == null ? 0 : 1)
                        .thenComparingInt(h -> h.contains() == null ? 0 : h.contains().length())
                        .thenComparing(Hint::updatedAt))
                .map(Hint::text).orElse(null);
    }

    public boolean everywhere(Actor actor) {
        return actor.admin() || actor.role() == ConsoleRole.OWNER || actor.role() == ConsoleRole.ADMIN;
    }

    /** Whether the person writes the hints of this project ({@code null}: of the whole client). */
    public boolean mayManage(Actor actor, UUID projectId) {
        if (everywhere(actor)) {
            return true;
        }
        var rules = access.projects();
        return projectId != null && rules != null && rules.roleIn(actor, projectId).filter(role -> role == ProjectRole.LEAD).isPresent();
    }

    @Transactional
    public void add(Actor actor, UUID projectId, Scope scope, String code, String contains, String text) {
        requireManage(actor, projectId);
        jdbc.update("INSERT INTO workspace_error_hint (client_id, project_id, scope, error_code, message_contains, hint, author) VALUES (?, ?, ?, ?, ?, ?, ?)",
                actor.clientId(), projectId, scope.name(), required(code, CODE_MAX, "hint.code"), optional(contains, CONTAINS_MAX, "hint.contains"),
                required(text, TEXT_MAX, "hint.text"), actor.accountId());
    }

    @Transactional
    public void update(Actor actor, long id, String code, String contains, String text) {
        requireManage(actor, projectOf(actor, id));
        jdbc.update("UPDATE workspace_error_hint SET error_code = ?, message_contains = ?, hint = ?, author = ?, updated_at = now() WHERE client_id = ? AND id = ?",
                required(code, CODE_MAX, "hint.code"), optional(contains, CONTAINS_MAX, "hint.contains"), required(text, TEXT_MAX, "hint.text"),
                actor.accountId(), actor.clientId(), id);
    }

    @Transactional
    public void delete(Actor actor, long id) {
        requireManage(actor, projectOf(actor, id));
        jdbc.update("DELETE FROM workspace_error_hint WHERE client_id = ? AND id = ?", actor.clientId(), id);
    }

    private UUID projectOf(Actor actor, long id) {
        var found = jdbc.query("SELECT project_id FROM workspace_error_hint WHERE client_id = ? AND id = ?",
                (rs, n) -> Objects.toString(rs.getObject(1), ""), actor.clientId(), id);
        if (found.isEmpty()) {
            throw new WorkspaceException("hint.unknown");
        }
        return found.getFirst().isEmpty() ? null : UUID.fromString(found.getFirst());
    }

    private void requireManage(Actor actor, UUID projectId) {
        if (!mayManage(actor, projectId)) {
            throw new WorkspaceException("forbidden");
        }
    }

    private static String required(String value, int max, String code) {
        String clean = optional(value, max, code);
        if (clean == null) {
            throw new WorkspaceException(code);
        }
        return clean;
    }

    private static String optional(String value, int max, String code) {
        String clean = value == null ? "" : value.strip();
        if (clean.length() > max) {
            throw new WorkspaceException(code);
        }
        return clean.isEmpty() ? null : clean;
    }
}
