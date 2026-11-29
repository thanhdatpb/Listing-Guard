package com.thanhdatpb.listingguard.api.workspace.profile;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The statements of the rule profiles (ADR-067, V64). Every one starts from {@code client_id = ?}: a project of another client has no profile here.
 * No statement reads a listing's text; a reason and a mark are the words of the person who wrote them.
 */
@Repository
@RuleProfilesEnabled
public class RuleProfileStore {

    public enum EventKind {
        SEED, LEVEL, ALLOW_ADD, ALLOW_REMOVE, COPY
    }

    /** A level as stored; {@code reason} is null for a default. */
    public record LevelRow(String ruleKey, RuleLevel level, String reason, Instant updatedAt, UUID updatedBy) {
    }

    public record AllowRow(UUID id, String markNorm, String markLabel, String reason, Instant createdAt, UUID createdBy, Instant removedAt, UUID removedBy) {

        public boolean active() {
            return removedAt == null;
        }
    }

    public record EventRow(long id, EventKind kind, String ruleKey, String markLabel, RuleLevel from, RuleLevel to, String reason, int version,
                           Instant at, UUID by) {
    }

    /** What a project's profile holds now: its version, the stored levels by rule key and the marks it allows. */
    public record Snapshot(UUID projectId, int version, Map<String, LevelRow> levels, List<AllowRow> allowed) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public RuleProfileStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    private static Instant at(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        OffsetDateTime time = rs.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    // ------------------------------------------------------------------ reading

    public Optional<Integer> version(UUID clientId, UUID projectId) {
        return jdbc.query("SELECT version FROM workspace_rule_profile WHERE client_id = ? AND project_id = ?", (rs, n) -> rs.getInt(1), clientId, projectId)
                .stream().findFirst();
    }

    /** The version of the profile of each project of the client; a project without a profile is absent. */
    public Map<UUID, Integer> versions(UUID clientId) {
        Map<UUID, Integer> versions = new LinkedHashMap<>();
        jdbc.query("SELECT project_id, version FROM workspace_rule_profile WHERE client_id = ?",
                rs -> {
                    versions.put(rs.getObject("project_id", UUID.class), rs.getInt("version"));
                }, clientId);
        return versions;
    }

    /** The version of the profile of the project of each seller account of the client (one statement); an account without a project is absent. */
    public Map<UUID, Integer> versionsByAccount(UUID clientId) {
        Map<UUID, Integer> versions = new LinkedHashMap<>();
        jdbc.query("SELECT a.id, p.version FROM workspace_account a JOIN workspace_rule_profile p ON p.project_id = a.project_id AND p.client_id = a.client_id "
                        + "WHERE a.client_id = ?", rs -> {
            versions.put(rs.getObject("id", UUID.class), rs.getInt("version"));
        }, clientId);
        return versions;
    }

    public Optional<Snapshot> snapshot(UUID clientId, UUID projectId) {
        Optional<Integer> version = version(clientId, projectId);
        if (version.isEmpty()) {
            return Optional.empty();
        }
        Map<String, LevelRow> levels = new LinkedHashMap<>();
        jdbc.query("SELECT rule_key, level, reason, updated_at, updated_by FROM workspace_rule_level WHERE client_id = ? AND project_id = ? ORDER BY rule_key",
                rs -> {
                    levels.put(rs.getString("rule_key"), new LevelRow(rs.getString("rule_key"), RuleLevel.valueOf(rs.getString("level")),
                            rs.getString("reason"), at(rs, "updated_at"), rs.getObject("updated_by", UUID.class)));
                }, clientId, projectId);
        return Optional.of(new Snapshot(projectId, version.get(), levels, allowed(clientId, projectId, true)));
    }

    /**
     * The version of a profile and its levels in one statement, without the allowlist: what a page that only shows levels needs (ADR-068 §8). Empty when the
     * project has no profile.
     */
    public Optional<Snapshot> snapshotForDisplay(UUID clientId, UUID projectId) {
        Integer[] version = new Integer[1];
        Map<String, LevelRow> levels = new LinkedHashMap<>();
        jdbc.query("SELECT p.version, l.rule_key, l.level, l.reason, l.updated_at, l.updated_by FROM workspace_rule_profile p LEFT JOIN workspace_rule_level l "
                + "ON l.client_id = p.client_id AND l.project_id = p.project_id WHERE p.client_id = ? AND p.project_id = ? ORDER BY l.rule_key", rs -> {
            version[0] = rs.getInt("version");
            if (rs.getString("rule_key") != null) {
                levels.put(rs.getString("rule_key"), new LevelRow(rs.getString("rule_key"), RuleLevel.valueOf(rs.getString("level")), rs.getString("reason"),
                        at(rs, "updated_at"), rs.getObject("updated_by", UUID.class)));
            }
        }, clientId, projectId);
        return version[0] == null ? Optional.empty() : Optional.of(new Snapshot(projectId, version[0], levels, List.of()));
    }

    /** The marks of the allowlist, the active ones only or the whole history, newest first. */
    public List<AllowRow> allowed(UUID clientId, UUID projectId, boolean activeOnly) {
        return jdbc.query("SELECT * FROM workspace_rule_allow WHERE client_id = ? AND project_id = ?" + (activeOnly ? " AND removed_at IS NULL" : "")
                        + " ORDER BY created_at DESC, id", (rs, n) -> new AllowRow(rs.getObject("id", UUID.class), rs.getString("mark_norm"),
                        rs.getString("mark_label"), rs.getString("reason"), at(rs, "created_at"), rs.getObject("created_by", UUID.class),
                        at(rs, "removed_at"), rs.getObject("removed_by", UUID.class)), clientId, projectId);
    }

    public List<EventRow> events(UUID clientId, UUID projectId, int max) {
        return jdbc.query("SELECT * FROM workspace_rule_event WHERE client_id = ? AND project_id = ? ORDER BY id DESC LIMIT ?", (rs, n) -> new EventRow(
                rs.getLong("id"), EventKind.valueOf(rs.getString("kind")), rs.getString("rule_key"), rs.getString("mark_label"),
                level(rs.getString("from_level")), level(rs.getString("to_level")), rs.getString("reason"), rs.getInt("profile_version"),
                at(rs, "created_at"), rs.getObject("created_by", UUID.class)), clientId, projectId, max);
    }

    private static RuleLevel level(String text) {
        return text == null ? null : RuleLevel.valueOf(text);
    }

    // ------------------------------------------------------------------ writing (the caller holds the transaction)

    /** Makes the profile of a project at version 1 with a level for each of {@code defaults}, unless it exists. Returns whether it made it. */
    public boolean seed(UUID clientId, UUID projectId, Map<String, RuleLevel> defaults, UUID by) {
        int made = jdbc.update("INSERT INTO workspace_rule_profile (project_id, client_id, version, created_at, updated_at, updated_by) "
                + "VALUES (?, ?, 1, ?, ?, ?) ON CONFLICT (project_id) DO NOTHING", projectId, clientId, now(), now(), by);
        if (made == 0) {
            return false;
        }
        defaults.forEach((key, level) -> jdbc.update("INSERT INTO workspace_rule_level (project_id, client_id, rule_key, level, reason, updated_at, updated_by) "
                + "VALUES (?, ?, ?, ?, NULL, ?, ?)", projectId, clientId, key, level.name(), now(), by));
        event(clientId, projectId, EventKind.SEED, null, null, null, null, null, 1, by);
        return true;
    }

    /** Moves the version by one and says who did it; returns the new version, empty when the project has no profile. */
    public Optional<Integer> bump(UUID clientId, UUID projectId, UUID by) {
        return jdbc.query("UPDATE workspace_rule_profile SET version = version + 1, updated_at = ?, updated_by = ? WHERE client_id = ? AND project_id = ? "
                + "RETURNING version", (rs, n) -> rs.getInt(1), now(), by, clientId, projectId).stream().findFirst();
    }

    public void putLevel(UUID clientId, UUID projectId, String ruleKey, RuleLevel level, String reason, UUID by) {
        jdbc.update("INSERT INTO workspace_rule_level (project_id, client_id, rule_key, level, reason, updated_at, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT (project_id, rule_key) DO UPDATE SET level = EXCLUDED.level, reason = EXCLUDED.reason, updated_at = EXCLUDED.updated_at, "
                + "updated_by = EXCLUDED.updated_by", projectId, clientId, ruleKey, level.name(), reason, now(), by);
    }

    public void event(UUID clientId, UUID projectId, EventKind kind, String ruleKey, String markLabel, RuleLevel from, RuleLevel to, String reason,
                      int version, UUID by) {
        jdbc.update("INSERT INTO workspace_rule_event (project_id, client_id, kind, rule_key, mark_label, from_level, to_level, reason, profile_version, "
                        + "created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", projectId, clientId, kind.name(), ruleKey, markLabel,
                from == null ? null : from.name(), to == null ? null : to.name(), reason, version, now(), by);
    }

    /** Adds a mark to the allowlist; false when the project already allows it. */
    public boolean addAllowed(UUID clientId, UUID projectId, String markNorm, String markLabel, String reason, UUID by) {
        try {
            jdbc.update("INSERT INTO workspace_rule_allow (project_id, client_id, mark_norm, mark_label, reason, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    projectId, clientId, markNorm, markLabel, reason, now(), by);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /** Ends an active entry; returns its label, empty when it is not an active entry of this project. */
    public Optional<String> removeAllowed(UUID clientId, UUID projectId, UUID id, UUID by) {
        return jdbc.query("UPDATE workspace_rule_allow SET removed_at = ?, removed_by = ? WHERE client_id = ? AND project_id = ? AND id = ? "
                + "AND removed_at IS NULL RETURNING mark_label", (rs, n) -> rs.getString(1), now(), by, clientId, projectId, id).stream().findFirst();
    }

    // ------------------------------------------------------------------ what the page counts

    /** Findings of the rules in the stored results of a project audited since {@code since}, by {@code pack|MARKETPLACE|ruleId}. */
    public Map<String, Long> occurrences(UUID clientId, UUID projectId, Instant since) {
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbc.query("SELECT f.pack, a.marketplace, f.rule_id, count(*) AS n FROM workspace_listing_finding f "
                + "JOIN workspace_listing_audit au ON au.listing_id = f.listing_id AND au.client_id = f.client_id "
                + "JOIN workspace_listing l ON l.id = f.listing_id AND l.client_id = f.client_id "
                + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE f.client_id = ? AND a.project_id = ? AND l.deleted_at IS NULL AND au.audited_at >= ? AND f.source = 'RULE' "
                + "GROUP BY f.pack, a.marketplace, f.rule_id", rs -> {
            String market = "clone-leftover".equals(rs.getString("pack")) ? RuleCatalog.ANY : rs.getString("marketplace");
            counts.merge(RuleCatalog.key(rs.getString("pack"), market, rs.getString("rule_id")), rs.getLong("n"), Long::sum);
        }, clientId, projectId, Timestamp.from(since));
        return counts;
    }

    /** Verdicts of the client on the rules of the listing checks since {@code since}: {@code pack|MARKETPLACE|ruleId} to {verdicts, falsePositives} (ADR-034). */
    public Map<String, long[]> verdicts(UUID clientId, Instant since) {
        Map<String, long[]> counts = new LinkedHashMap<>();
        jdbc.query("SELECT marketplace_code, rule_id, count(*) AS n, count(*) FILTER (WHERE verdict = 'FALSE_POSITIVE') AS fp FROM finding_verdict "
                + "WHERE client_id = ? AND pack_id = 'listing-rules' AND updated_at >= ? GROUP BY marketplace_code, rule_id", rs -> {
            counts.put(RuleCatalog.key(RuleCatalog.LISTING_PACK, rs.getString("marketplace_code"), rs.getString("rule_id")),
                    new long[] {rs.getLong("n"), rs.getLong("fp")});
        }, clientId, Timestamp.from(since));
        return counts;
    }

    /**
     * Verdicts on the findings of the workspace's listings of one project since {@code since} (ADR-068 §5): {@code pack|MARKETPLACE|ruleId} to {verdicts,
     * falsePositives}, in the shape {@link #verdicts} has, so the two can be added. The project is that of the listing's seller account.
     */
    public Map<String, long[]> workspaceVerdicts(UUID clientId, UUID projectId, Instant since) {
        Map<String, long[]> counts = new LinkedHashMap<>();
        jdbc.query("SELECT v.pack_id, v.marketplace, v.rule_id, count(*) AS n, count(*) FILTER (WHERE v.verdict = 'FALSE_POSITIVE') AS fp "
                + "FROM workspace_finding_verdict v JOIN workspace_listing l ON l.id = v.listing_id AND l.client_id = v.client_id "
                + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE v.client_id = ? AND a.project_id = ? AND v.updated_at >= ? GROUP BY v.pack_id, v.marketplace, v.rule_id", rs -> {
            counts.put(RuleCatalog.key(rs.getString("pack_id"), rs.getString("marketplace"), rs.getString("rule_id")),
                    new long[] {rs.getLong("n"), rs.getLong("fp")});
        }, clientId, projectId, Timestamp.from(since));
        return counts;
    }

    /** A project of a client, for the start-up pass. */
    public record ProjectRef(UUID clientId, UUID projectId) {
    }

    /** The projects that have no profile yet (made before the profiles were switched on). */
    public List<ProjectRef> unseeded() {
        return jdbc.query("SELECT p.client_id, p.id FROM workspace_project p WHERE NOT EXISTS (SELECT 1 FROM workspace_rule_profile r WHERE r.project_id = p.id)",
                (rs, n) -> new ProjectRef(rs.getObject("client_id", UUID.class), rs.getObject("id", UUID.class)));
    }
}
