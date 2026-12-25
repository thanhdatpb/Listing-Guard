package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.trademark.catalog.load.NormalizationIdentity;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/**
 * The activation log of trademark catalog versions (ADR-009, PR A2d, V31): which stored version is served by a runtime that
 * follows the log ({@code listing-guard.trademark.activation.follow=true}). A row is only ever added: activating, rolling
 * back and activating again are new rows, and the latest row names the served version.
 *
 * <p>A version can be activated only when it exists, is not a DEMO catalog (a DEMO catalog is served only through
 * {@code listing-guard.trademark.catalog-version}, which is what decides the DEMO banner), and was normalized like the active
 * ruleset normalizes (the runtime would refuse it otherwise). Callers that change the log while a sync could run hold
 * {@link TrademarkCatalogLock}.
 */
@Component
public class CatalogActivations {

    /** Why a version was activated; keep in sync with the {@code CHECK} of V31. */
    public enum Reason { SYNC, ROLLBACK, MANUAL }

    /**
     * One row of the log.
     *
     * @param catalogVersionId null once that version was deleted; {@code catalogVersion} still names it
     */
    public record Activation(long id, Long catalogVersionId, String catalogVersion, Reason reason, Long syncRunId,
                             String note, Instant activatedAt) {
    }

    /**
     * A stored catalog version.
     *
     * @param madeBySync true when a {@code uspto-sync} run made it (only those are deleted by the sync's retention)
     */
    public record CatalogVersion(long id, String version, String label, LocalDate sourceDate, Instant importedAt,
                                 int entries, NormalizationIdentity normalization, boolean madeBySync) {
    }

    static final int MAX_NOTE_CHARS = 500;

    private static final Logger log = LoggerFactory.getLogger(CatalogActivations.class);

    /** The columns of a version, read through the alias {@code v}; whether a uspto-sync run made it (V32). */
    private static final String VERSION_COLUMNS = """
            v.id, v.version, v.label, v.source_date, v.imported_at, v.records_loaded, v.pack_id, v.normalization_version,
            v.normalization_hash,
            EXISTS (SELECT 1 FROM uspto_sync_run r WHERE r.catalog_version_id = v.id) AS made_by_sync""";

    private static final RowMapper<Activation> ACTIVATION = (rs, i) -> new Activation(rs.getLong("id"),
            nullableLong(rs, "catalog_version_id"), rs.getString("catalog_version"), Reason.valueOf(rs.getString("reason")),
            nullableLong(rs, "sync_run_id"), rs.getString("note"), rs.getTimestamp("activated_at").toInstant());

    private static final RowMapper<CatalogVersion> VERSION = (rs, i) -> new CatalogVersion(rs.getLong("id"),
            rs.getString("version"), rs.getString("label"), rs.getDate("source_date").toLocalDate(),
            rs.getTimestamp("imported_at").toInstant(), rs.getInt("records_loaded"),
            new NormalizationIdentity(rs.getString("pack_id"), rs.getString("normalization_version"),
                    rs.getString("normalization_hash").trim()), rs.getBoolean("made_by_sync"));

    private final JdbcTemplate jdbc;
    private final TrademarkRulesets rulesets;

    public CatalogActivations(JdbcTemplate jdbc, TrademarkRulesets rulesets) {
        this.jdbc = jdbc;
        this.rulesets = rulesets;
    }

    /** The latest activation: what a runtime that follows the log serves. */
    public Optional<Activation> current() {
        return jdbc.query("SELECT * FROM trademark_catalog_activation ORDER BY id DESC LIMIT 1", ACTIVATION).stream()
                .findFirst();
    }

    /** The id of the latest activation, without reading the row; empty when nothing was ever activated. */
    public Optional<Long> currentId() {
        return Optional.ofNullable(jdbc.queryForObject("SELECT max(id) FROM trademark_catalog_activation", Long.class));
    }

    /** The latest activations, newest first. */
    public List<Activation> history(int limit) {
        return jdbc.query("SELECT * FROM trademark_catalog_activation ORDER BY id DESC LIMIT ?", ACTIVATION, limit);
    }

    /** Every stored catalog version, newest first. */
    public List<CatalogVersion> catalogs() {
        return jdbc.query("SELECT " + VERSION_COLUMNS + " FROM trademark_catalog_version v ORDER BY v.id DESC", VERSION);
    }

    public Optional<CatalogVersion> latestImport() {
        return jdbc.query("SELECT " + VERSION_COLUMNS + " FROM trademark_catalog_version v ORDER BY v.id DESC LIMIT 1", VERSION)
                .stream().findFirst();
    }

    public Optional<CatalogVersion> find(String version) {
        return jdbc.query("SELECT " + VERSION_COLUMNS + " FROM trademark_catalog_version v WHERE v.version = ?", VERSION,
                version).stream().findFirst();
    }

    public Optional<CatalogVersion> find(long id) {
        return jdbc.query("SELECT " + VERSION_COLUMNS + " FROM trademark_catalog_version v WHERE v.id = ?", VERSION, id)
                .stream().findFirst();
    }

    /**
     * Why the version cannot be served through the log, or null when it can.
     */
    public String problem(CatalogVersion version) {
        if (TrademarkProperties.isDemo(version.version())) {
            return "'" + version.version() + "' is a DEMO catalog (invented marks); a DEMO catalog is served only through "
                    + "listing-guard.trademark.catalog-version, never through the activation log";
        }
        NormalizationIdentity active = NormalizationIdentity.of(rulesets.ruleset());
        if (!active.equals(version.normalization())) {
            return "'" + version.version() + "' was normalized with " + version.normalization()
                    + ", the active ruleset normalizes with " + active + "; import it again with the active ruleset";
        }
        if (!usableImport(jdbc, version.id())) {
            return "'" + version.version() + "' has no usable entries or its import metadata does not match the stored rows";
        }
        return null;
    }

    /** Used only by activation and runtime loading. Counting an entire version never happens in a web request. */
    static boolean usableImport(JdbcTemplate jdbc, long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM trademark_catalog_version v WHERE v.id = ?
                    AND records_loaded > 0 AND records_read::bigint = records_filtered::bigint + records_merged + records_loaded
                    AND EXISTS (SELECT 1 FROM trademark_catalog_source s WHERE s.catalog_version_id = v.id)
                    AND (SELECT count(*) FROM trademark_entry e WHERE e.catalog_version_id = v.id) = records_loaded
                    AND EXISTS (SELECT 1 FROM trademark_entry e WHERE e.catalog_version_id = v.id
                                AND btrim(e.normalized) <> '' AND cardinality(e.nice_classes) > 0
                                AND e.status IN ('REGISTERED', 'PENDING')))
                """, Boolean.class, id));
    }

    /**
     * Activates a stored version by name.
     *
     * @throws IllegalArgumentException when it does not exist or cannot be served
     */
    public Activation activate(String version, Reason reason, Long syncRunId, String note) {
        CatalogVersion target = find(version).orElseThrow(() -> new IllegalArgumentException("Catalog version '" + version
                + "' does not exist; `admin catalog list` shows the stored versions."));
        return activate(target, reason, syncRunId, note);
    }

    /**
     * Activates a stored version by id.
     *
     * @throws IllegalArgumentException when it does not exist or cannot be served
     */
    public Activation activate(long catalogVersionId, Reason reason, Long syncRunId, String note) {
        CatalogVersion target = find(catalogVersionId).orElseThrow(() -> new IllegalArgumentException(
                "Catalog version id " + catalogVersionId + " does not exist."));
        return activate(target, reason, syncRunId, note);
    }

    private Activation activate(CatalogVersion target, Reason reason, Long syncRunId, String note) {
        String problem = problem(target);
        if (problem != null) {
            throw new IllegalArgumentException("Cannot activate " + problem + ".");
        }
        String bounded = note == null || note.isBlank() ? null : printable(note);
        // counted before the version is named as the served one, so that a runtime that takes it up finds the counts (ADR-134)
        CatalogWordCounts.count(jdbc, target.id());
        Map<String, Object> row = jdbc.queryForMap("""
                INSERT INTO trademark_catalog_activation (catalog_version_id, catalog_version, reason, sync_run_id, note)
                VALUES (?, ?, ?, ?, ?) RETURNING id, activated_at""", target.id(), target.version(), reason.name(),
                syncRunId, bounded);
        Activation activation = new Activation(((Number) row.get("id")).longValue(), target.id(), target.version(), reason,
                syncRunId, bounded, ((Timestamp) row.get("activated_at")).toInstant());
        log.info("Trademark catalog version {} activated ({}{}), activation {}", target.version(), reason,
                syncRunId == null ? "" : ", uspto-sync run " + syncRunId, activation.id());
        return activation;
    }

    /**
     * Activates, as a {@link Reason#ROLLBACK}, the named version, or else the version that was activated (by the sync or by
     * hand, not by a rollback) before the served one was, skipping versions that are gone or cannot be served. The order is
     * the order of the log, not of the catalog ids (a version a sync reused keeps its older id). So a second rollback goes
     * one step further back, and never forward to the version the first one left.
     *
     * @param toVersion the version to serve; null for the one before
     * @throws IllegalStateException    when nothing was ever activated, or there is no earlier version to serve
     * @throws IllegalArgumentException when the named version does not exist, cannot be served or is already served
     */
    public Activation rollback(String toVersion, String note) {
        Activation current = current().orElseThrow(() -> new IllegalStateException(
                "No catalog version has been activated, so there is nothing to roll back."));
        if (toVersion != null) {
            CatalogVersion target = find(toVersion).orElseThrow(() -> new IllegalArgumentException("Catalog version '"
                    + toVersion + "' does not exist; `admin catalog list` shows the stored versions."));
            if (current.catalogVersionId() != null && current.catalogVersionId() == target.id()) {
                throw new IllegalArgumentException("'" + toVersion + "' is already the served version.");
            }
            return activate(target, Reason.ROLLBACK, null, note);
        }
        // the served version's own place in the log: its latest activation that was not a rollback, or this activation
        Long boundary = current.catalogVersionId() == null ? null : jdbc.queryForObject("""
                SELECT max(id) FROM trademark_catalog_activation WHERE catalog_version_id = ? AND reason <> 'ROLLBACK'""",
                Long.class, current.catalogVersionId());
        long before = boundary == null ? current.id() : boundary;
        long served = current.catalogVersionId() == null ? -1 : current.catalogVersionId();
        List<String> skipped = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (Long candidateId : jdbc.queryForList("""
                SELECT catalog_version_id FROM trademark_catalog_activation
                WHERE id < ? AND reason <> 'ROLLBACK' AND catalog_version_id IS NOT NULL AND catalog_version_id <> ?
                ORDER BY id DESC""", Long.class, before, served)) {
            if (!seen.add(candidateId)) {
                continue;
            }
            Optional<CatalogVersion> candidate = find(candidateId);
            if (candidate.isEmpty()) {
                continue;
            }
            String problem = problem(candidate.get());
            if (problem == null) {
                return activate(candidate.get(), Reason.ROLLBACK, null, note);
            }
            skipped.add(problem);
        }
        throw new IllegalStateException("No earlier catalog version that was served can be served again"
                + (skipped.isEmpty() ? "" : " (" + String.join("; ", skipped) + ")")
                + ". Name one with --to=<version>.");
    }

    private static String printable(String text) {
        StringBuilder out = new StringBuilder();
        text.strip().codePoints().forEach(c -> out.appendCodePoint(Character.isISOControl(c) ? ' ' : c));
        return out.length() <= MAX_NOTE_CHARS ? out.toString() : out.substring(0, MAX_NOTE_CHARS);
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
