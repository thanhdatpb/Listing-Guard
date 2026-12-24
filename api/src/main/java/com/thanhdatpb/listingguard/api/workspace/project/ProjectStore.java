package com.thanhdatpb.listingguard.api.workspace.project;

import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Member;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Transfer;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * The tables of V63: projects, their settings, brands, members, the remembered choice of the picker and the history of transfers (ADR-066).
 * Every statement starts from {@code client_id = ?}; a project, brand or person of another client is simply not found.
 */
@Repository
@ProjectsEnabled
public class ProjectStore {

    public static final int NAME_MAX = 120;
    public static final int CODE_MAX = 16;
    public static final int DESCRIPTION_MAX = 500;

    private static final RowMapper<Project> PROJECT = (rs, n) -> new Project(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class),
            rs.getString("name"), rs.getString("code"), rs.getString("description"), rs.getBoolean("enabled"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant());
    private static final RowMapper<Brand> BRAND = (rs, n) -> new Brand(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class),
            rs.getObject("project_id", UUID.class), rs.getString("name"), rs.getString("code"), rs.getBoolean("enabled"));

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final org.springframework.context.ApplicationEventPublisher events;

    public ProjectStore(JdbcTemplate jdbc, Clock clock, org.springframework.context.ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.events = events;
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    // ------------------------------------------------------------------ projects

    public List<Project> projects(UUID clientId) {
        return jdbc.query("SELECT * FROM workspace_project WHERE client_id = ? ORDER BY lower(name)", PROJECT, clientId);
    }

    /** One project of a person's grants: the project, their role in it (null: none) and the project's {@code export.permission} (null: never set). */
    public record GrantRow(Project project, ProjectRole role, Map<String, String> settings, Map<UUID, String> brandCodes, int unread) {
    }

    /**
     * The projects of the client with what one person holds in each, in one statement (a page asks for it on every request): the project, the person's
     * membership, the settings of the project and the codes of its brands (the page of a family asks whether each SKU fits the pattern, ADR-070, and that must not
     * cost a statement for each row). A pair is joined with the unit separator, which neither a setting nor a code holds.
     */
    public List<GrantRow> grantRows(UUID clientId, UUID accountId) {
        // the review's count of what the person was told and did not read yet (ADR-072), only where the review exists: otherwise its table is not read
        String unread = review ? "(SELECT count(*) FROM workspace_notification n WHERE n.recipient_id = ? AND n.read_at IS NULL AND n.client_id = p.client_id)" : "0";
        Object[] args = review ? new Object[] {accountId, accountId, clientId} : new Object[] {accountId, clientId};
        return jdbc.query("SELECT p.*, m.role AS member_role, " + unread + " AS unread, "
                + "ARRAY(SELECT s.setting_key || chr(31) || s.setting_value FROM workspace_project_setting s WHERE s.project_id = p.id AND s.client_id = p.client_id) AS settings, "
                + "ARRAY(SELECT b.id::text || chr(31) || b.code FROM workspace_brand b WHERE b.project_id = p.id AND b.client_id = p.client_id) AS brand_codes "
                + "FROM workspace_project p LEFT JOIN workspace_project_member m ON m.project_id = p.id AND m.client_id = p.client_id AND m.account_id = ? AND m.enabled "
                + "WHERE p.client_id = ? ORDER BY lower(p.name)",
                (rs, n) -> {
                    Map<UUID, String> codes = new java.util.HashMap<>();
                    pairs(rs.getArray("brand_codes")).forEach((id, code) -> codes.put(UUID.fromString(id), code));
                    return new GrantRow(PROJECT.mapRow(rs, n), rs.getString("member_role") == null ? null : ProjectRole.valueOf(rs.getString("member_role")),
                            pairs(rs.getArray("settings")), codes, rs.getInt("unread"));
                }, args);
    }

    /** Whether the review (ADR-072) exists, set once at startup. */
    private boolean review;

    @org.springframework.beans.factory.annotation.Value("#{${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
            + "&& ${listing-guard.workspace.projects.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false} "
            + "&& ${listing-guard.workspace.families.enabled:false}}")
    void setReview(boolean review) {
        this.review = review;
    }

    private static Map<String, String> pairs(java.sql.Array array) throws java.sql.SQLException {
        Map<String, String> found = new java.util.HashMap<>();
        for (String pair : (String[]) array.getArray()) {
            int at = pair.indexOf(31);
            found.put(pair.substring(0, at), pair.substring(at + 1));
        }
        return found;
    }

    public Optional<Project> project(UUID clientId, UUID id) {
        return jdbc.query("SELECT * FROM workspace_project WHERE id = ? AND client_id = ?", PROJECT, id, clientId).stream().findFirst();
    }

    public Project createProject(UUID clientId, String name, String code, String description) {
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO workspace_project (id, client_id, name, code, description, enabled, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?, TRUE, ?, ?)", id, clientId, name, code, description, now(), now());
        } catch (DuplicateKeyException e) {
            throw new ProjectException(e.getMessage() != null && e.getMessage().contains("uq_workspace_project_code") ? "project.code.duplicate"
                    : "project.name.duplicate");
        }
        events.publishEvent(new ProjectCreated(clientId, id));
        return project(clientId, id).orElseThrow();
    }

    public boolean updateProject(UUID clientId, UUID id, String name, String code, String description, boolean enabled) {
        try {
            return jdbc.update("UPDATE workspace_project SET name = ?, code = ?, description = ?, enabled = ?, updated_at = ? WHERE id = ? AND client_id = ?",
                    name, code, description, enabled, now(), id, clientId) == 1;
        } catch (DuplicateKeyException e) {
            throw new ProjectException(e.getMessage() != null && e.getMessage().contains("uq_workspace_project_code") ? "project.code.duplicate"
                    : "project.name.duplicate");
        }
    }

    /** How many accounts, brands and people a project has (the list of projects). */
    public record Summary(long accounts, long brands, long members) {
    }

    public Map<UUID, Summary> summaries(UUID clientId) {
        Map<UUID, Summary> summaries = new HashMap<>();
        jdbc.query("SELECT p.id, (SELECT COUNT(*) FROM workspace_account a WHERE a.client_id = p.client_id AND a.project_id = p.id) AS accounts, "
                + "(SELECT COUNT(*) FROM workspace_brand b WHERE b.client_id = p.client_id AND b.project_id = p.id) AS brands, "
                + "(SELECT COUNT(*) FROM workspace_project_member m WHERE m.client_id = p.client_id AND m.project_id = p.id) AS members "
                + "FROM workspace_project p WHERE p.client_id = ?", rs -> {
            summaries.put(rs.getObject("id", UUID.class), new Summary(rs.getLong("accounts"), rs.getLong("brands"), rs.getLong("members")));
        }, clientId);
        return summaries;
    }

    // ------------------------------------------------------------------ settings

    /** The values that were set; a key that was never set is not in the map (its default is in {@link ProjectSettings}). */
    public Map<String, String> settings(UUID clientId, UUID projectId) {
        Map<String, String> values = new LinkedHashMap<>();
        jdbc.query("SELECT setting_key, setting_value FROM workspace_project_setting WHERE client_id = ? AND project_id = ? ORDER BY setting_key",
                rs -> {
                    values.put(rs.getString(1), rs.getString(2));
                }, clientId, projectId);
        return values;
    }

    public void lockSettings(UUID clientId, UUID projectId) {
        jdbc.query("SELECT id FROM workspace_project WHERE client_id = ? AND id = ? FOR UPDATE",
                rs -> {}, clientId, projectId);
    }

    public void putSetting(UUID clientId, UUID projectId, ProjectSettings.Definition definition, String value, UUID by) {
        jdbc.update("INSERT INTO workspace_project_setting (client_id, project_id, setting_key, value_type, setting_value, updated_at, updated_by) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (project_id, setting_key) DO UPDATE SET setting_value = EXCLUDED.setting_value, "
                + "value_type = EXCLUDED.value_type, updated_at = EXCLUDED.updated_at, updated_by = EXCLUDED.updated_by", clientId, projectId,
                definition.key(), definition.type().name(), value, now(), by);
    }

    // ------------------------------------------------------------------ brands

    public List<Brand> brands(UUID clientId, UUID projectId) {
        return jdbc.query("SELECT * FROM workspace_brand WHERE client_id = ? AND project_id = ? ORDER BY lower(name)", BRAND, clientId, projectId);
    }

    public Optional<Brand> brand(UUID clientId, UUID id) {
        return jdbc.query("SELECT * FROM workspace_brand WHERE id = ? AND client_id = ?", BRAND, id, clientId).stream().findFirst();
    }

    public Brand createBrand(UUID clientId, UUID projectId, String name, String code) {
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO workspace_brand (id, client_id, project_id, name, code, enabled, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?, TRUE, ?, ?)", id, clientId, projectId, name, code, now(), now());
        } catch (DuplicateKeyException e) {
            throw new ProjectException(e.getMessage() != null && e.getMessage().contains("uq_workspace_brand_code") ? "brand.code.duplicate"
                    : "brand.name.duplicate");
        }
        return brand(clientId, id).orElseThrow();
    }

    public boolean updateBrand(UUID clientId, UUID id, String name, String code, boolean enabled) {
        try {
            return jdbc.update("UPDATE workspace_brand SET name = ?, code = ?, enabled = ?, updated_at = ? WHERE id = ? AND client_id = ?", name, code,
                    enabled, now(), id, clientId) == 1;
        } catch (DuplicateKeyException e) {
            throw new ProjectException(e.getMessage() != null && e.getMessage().contains("uq_workspace_brand_code") ? "brand.code.duplicate"
                    : "brand.name.duplicate");
        }
    }

    // ------------------------------------------------------------------ members

    public List<Member> members(UUID clientId, UUID projectId) {
        return jdbc.query("SELECT m.account_id, a.email, m.role, m.created_at, m.enabled, a.role AS console_role FROM workspace_project_member m JOIN account a ON a.id = m.account_id "
                + "WHERE m.client_id = ? AND m.project_id = ? AND a.client_id = m.client_id ORDER BY lower(a.email)",
                (rs, n) -> new Member(rs.getObject("account_id", UUID.class), rs.getString("email"), ProjectRole.valueOf(rs.getString("role")),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getBoolean("enabled"), ConsoleRole.valueOf(rs.getString("console_role"))), clientId, projectId);
    }

    /** An account of the client with one of its memberships, locked or not; {@code projectId} and {@code role} are null for an account that has none. */
    public record Placed(UUID accountId, String email, String displayName, ConsoleRole consoleRole, UUID projectId, ProjectRole role, boolean enabled) {
    }

    /** Every account of the client with every project it is in, by e-mail (ADR-126): one row for each membership, one row for an account without any. */
    public List<Placed> people(UUID clientId) {
        return jdbc.query("SELECT a.id, a.email, a.display_name, a.role AS console_role, m.project_id, m.role AS member_role, coalesce(m.enabled, FALSE) AS enabled "
                + "FROM account a LEFT JOIN workspace_project_member m ON m.account_id = a.id AND m.client_id = a.client_id WHERE a.client_id = ? "
                + "ORDER BY lower(a.email), a.id", (rs, n) -> new Placed(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("display_name"),
                ConsoleRole.valueOf(rs.getString("console_role")), rs.getObject("project_id", UUID.class),
                rs.getString("member_role") == null ? null : ProjectRole.valueOf(rs.getString("member_role")), rs.getBoolean("enabled")), clientId);
    }

    /** How many accounts of the client are in no project and so see nothing: not an OWNER or an ADMIN, who see every project without being in one. */
    public int withoutProject(UUID clientId) {
        return jdbc.queryForObject("SELECT count(*) FROM account a WHERE a.client_id = ? AND a.role NOT IN ('OWNER', 'ADMIN') "
                + "AND NOT EXISTS (SELECT 1 FROM workspace_project_member m WHERE m.account_id = a.id AND m.client_id = a.client_id)", Integer.class, clientId);
    }

    /** The leads of every project of the client, by project; a project without one is absent. */
    public Map<UUID, java.util.Set<UUID>> leadsByProject(UUID clientId) {
        Map<UUID, java.util.Set<UUID>> leads = new HashMap<>();
        jdbc.query("SELECT m.project_id, m.account_id FROM workspace_project_member m JOIN account a ON a.id = m.account_id AND a.client_id = m.client_id "
                + "WHERE m.client_id = ? AND m.role = 'LEAD' AND m.enabled AND a.role <> 'TRADEMARK_REVIEWER' ORDER BY m.account_id", rs -> {
            leads.computeIfAbsent(rs.getObject(1, UUID.class), id -> new java.util.LinkedHashSet<>()).add(rs.getObject(2, UUID.class));
        }, clientId);
        return leads;
    }

    /** The projects a person is in and their role in each. */
    public Map<UUID, ProjectRole> memberships(UUID clientId, UUID accountId) {
        Map<UUID, ProjectRole> roles = new HashMap<>();
        jdbc.query("SELECT project_id, role FROM workspace_project_member WHERE client_id = ? AND account_id = ? AND enabled", rs -> {
            roles.put(rs.getObject(1, UUID.class), ProjectRole.valueOf(rs.getString(2)));
        }, clientId, accountId);
        return roles;
    }

    /** Adds the person or changes their role. The person must be a console account of the same client (the key is checked by the caller). */
    public void putMember(UUID clientId, UUID projectId, UUID accountId, ProjectRole role, UUID by) {
        jdbc.update("INSERT INTO workspace_project_member (client_id, project_id, account_id, role, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT (project_id, account_id) DO UPDATE SET role = EXCLUDED.role", clientId, projectId, accountId, role.name(), now(), by);
    }

    public boolean setMemberEnabled(UUID clientId, UUID projectId, UUID accountId, boolean enabled) {
        return jdbc.update("UPDATE workspace_project_member SET enabled = ? WHERE client_id = ? AND project_id = ? AND account_id = ?",
                enabled, clientId, projectId, accountId) == 1;
    }

    public boolean removeMember(UUID clientId, UUID projectId, UUID accountId) {
        return jdbc.update("DELETE FROM workspace_project_member WHERE client_id = ? AND project_id = ? AND account_id = ?", clientId, projectId,
                accountId) == 1;
    }

    public long leads(UUID clientId, UUID projectId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_project_member WHERE client_id = ? AND project_id = ? AND role = 'LEAD' AND enabled", Long.class,
                clientId, projectId);
    }

    // ------------------------------------------------------------------ the picker's memory

    public Optional<UUID> chosen(UUID clientId, UUID accountId) {
        return jdbc.query("SELECT project_id FROM workspace_project_pref WHERE client_id = ? AND account_id = ?",
                rs -> rs.next() ? Optional.ofNullable(rs.getObject(1, UUID.class)) : Optional.<UUID>empty(), clientId, accountId);
    }

    /** Whether the person ever chose in the picker; choosing all projects counts. */
    public boolean hasChoice(UUID clientId, UUID accountId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_project_pref WHERE client_id = ? AND account_id = ?", Integer.class,
                clientId, accountId) > 0;
    }

    public void choose(UUID clientId, UUID accountId, UUID projectId) {
        jdbc.update("INSERT INTO workspace_project_pref (client_id, account_id, project_id, updated_at) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT (account_id) DO UPDATE SET project_id = EXCLUDED.project_id, updated_at = EXCLUDED.updated_at", clientId, accountId,
                projectId, now());
    }

    // ------------------------------------------------------------------ accounts and transfers

    /** The project of each seller account of the client (null while an account has none). */
    public Map<UUID, UUID> accountProjects(UUID clientId) {
        Map<UUID, UUID> projects = new HashMap<>();
        jdbc.query("SELECT id, project_id FROM workspace_account WHERE client_id = ?", rs -> {
            projects.put(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class));
        }, clientId);
        return projects;
    }

    public void recordTransfer(UUID clientId, UUID projectId, UUID from, UUID to, UUID movedBy, int listings) {
        jdbc.update("INSERT INTO workspace_listing_transfer (client_id, project_id, from_account, to_account, moved_by, listings, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", clientId, projectId, from, to, movedBy, listings, now());
    }

    public List<Transfer> transfers(UUID clientId, UUID projectId, int max) {
        return jdbc.query("SELECT id, project_id, from_account, to_account, moved_by, listings, created_at FROM workspace_listing_transfer "
                + "WHERE client_id = ? AND project_id = ? ORDER BY created_at DESC LIMIT ?", (rs, n) -> new Transfer(rs.getObject("id", UUID.class),
                rs.getObject("project_id", UUID.class), rs.getObject("from_account", UUID.class), rs.getObject("to_account", UUID.class),
                rs.getObject("moved_by", UUID.class), rs.getInt("listings"), rs.getObject("created_at", OffsetDateTime.class).toInstant()),
                clientId, projectId, max);
    }
}
