package com.thanhdatpb.listingguard.api.trademark.sync;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/**
 * The state of the {@code uspto-sync} job in the database (ADR-009, PR A2d, V32): the files it knows and its runs. A file
 * that is {@link FileStatus#STORED} is never fetched or copied again. Messages and errors are bounded and never hold a key.
 */
@Component
public class UsptoSyncStore {

    /** Keep these enums equal to the {@code CHECK} constraints of V32. */
    public enum Kind { DAILY, BACKFILE }

    public enum Origin { DOWNLOAD, OFFLINE }

    public enum FileStatus { PENDING, STORED, FAILED, IGNORED, REMOVED }

    public enum Mode { OFFLINE, DOWNLOAD, STORE }

    public enum RunStatus { RUNNING, ACTIVATED, IMPORTED, NO_CHANGE, BLOCKED, FAILED }

    public record ConvertedCheckpoint(String sha256, long recordsRead, long recordsWritten) {}

    /** One file the sync knows. */
    public record SyncFile(long id, Kind kind, String name, LocalDate dataDate, Origin origin, FileStatus status,
                           Long sizeBytes, String sha256, Long sourceSizeBytes, String sourceChecksum, int attempts,
                           String error, Instant storedAt) {
    }

    /** What a finished run did. */
    public record RunSummary(int filesAdded, int filesFailed, Integer inputFiles, String inputDigest, Long recordsRead,
                             Long recordsWritten, String outputSha256, Long catalogVersionId, String catalogVersion,
                             String message) {

        public static RunSummary of(int filesAdded, int filesFailed, String message) {
            return new RunSummary(filesAdded, filesFailed, null, null, null, null, null, null, null, message);
        }
    }

    /** One run. */
    public record Run(long id, Mode mode, boolean backfile, RunStatus status, Instant startedAt, Instant finishedAt,
                      String inputDigest, Long catalogVersionId, String catalogVersion, String message) {
    }

    static final int MAX_ERROR_CHARS = 500;
    static final int MAX_MESSAGE_CHARS = 1000;

    private static final RowMapper<SyncFile> FILE = (rs, i) -> new SyncFile(rs.getLong("id"),
            Kind.valueOf(rs.getString("kind")), rs.getString("file_name"), rs.getDate("data_date").toLocalDate(),
            Origin.valueOf(rs.getString("origin")), FileStatus.valueOf(rs.getString("status")),
            nullableLong(rs, "size_bytes"), trimmed(rs.getString("sha256")), nullableLong(rs, "source_size_bytes"),
            rs.getString("source_checksum"), rs.getInt("attempts"), rs.getString("error"),
            instant(rs.getTimestamp("stored_at")));

    private static final RowMapper<Run> RUN = (rs, i) -> new Run(rs.getLong("id"), Mode.valueOf(rs.getString("mode")),
            rs.getBoolean("backfile"), RunStatus.valueOf(rs.getString("status")), instant(rs.getTimestamp("started_at")),
            instant(rs.getTimestamp("finished_at")), trimmed(rs.getString("input_digest")),
            nullableLong(rs, "catalog_version_id"), rs.getString("catalog_version"), rs.getString("message"));

    private final JdbcTemplate jdbc;

    public UsptoSyncStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // --- files ---

    public List<SyncFile> files(Kind kind) {
        return jdbc.query("SELECT * FROM uspto_sync_file WHERE kind = ? ORDER BY data_date, file_name", FILE, kind.name());
    }

    public Optional<SyncFile> file(Kind kind, String name) {
        return jdbc.query("SELECT * FROM uspto_sync_file WHERE kind = ? AND file_name = ?", FILE, kind.name(), name)
                .stream().findFirst();
    }

    /**
     * Records a file the source lists; a file already known keeps its status and gets the listed size and checksum when it
     * is not stored yet.
     */
    public void listed(Kind kind, String name, LocalDate dataDate, Long sourceSize, String sourceChecksum, long runId) {
        jdbc.update("""
                INSERT INTO uspto_sync_file (kind, file_name, data_date, origin, status, source_size_bytes, source_checksum,
                    first_run_id)
                VALUES (?, ?, ?, 'DOWNLOAD', 'PENDING', ?, ?, ?)
                ON CONFLICT (kind, file_name) DO UPDATE
                    SET source_size_bytes = EXCLUDED.source_size_bytes, source_checksum = EXCLUDED.source_checksum,
                        updated_at = now()
                    WHERE uspto_sync_file.status IN ('PENDING', 'FAILED')""",
                kind.name(), name, dataDate, sourceSize, bounded(sourceChecksum, 200), runId);
    }

    /** Records a verified file in the store. */
    public void stored(Kind kind, String name, LocalDate dataDate, Origin origin, long sizeBytes, String sha256,
                       int attempts, long runId) {
        jdbc.update("""
                INSERT INTO uspto_sync_file (kind, file_name, data_date, origin, status, size_bytes, sha256, attempts,
                    stored_at, first_run_id)
                VALUES (?, ?, ?, ?, 'STORED', ?, ?, ?, now(), ?)
                ON CONFLICT (kind, file_name) DO UPDATE
                    SET origin = EXCLUDED.origin, status = 'STORED', size_bytes = EXCLUDED.size_bytes,
                        sha256 = EXCLUDED.sha256, attempts = uspto_sync_file.attempts + EXCLUDED.attempts, error = NULL,
                        stored_at = now(), updated_at = now(), data_date = EXCLUDED.data_date""",
                kind.name(), name, dataDate, origin.name(), sizeBytes, sha256, attempts, runId);
    }

    void downloadStarted(Kind kind, String name) {
        jdbc.update("""
                UPDATE uspto_sync_file SET attempts = attempts + 1, updated_at = now()
                WHERE kind = ? AND file_name = ? AND status IN ('PENDING', 'FAILED')""", kind.name(), name);
    }

    /** Records that fetching a file failed this run; it stays to be tried again. */
    public void failed(Kind kind, String name, int attempts, String error) {
        jdbc.update("""
                UPDATE uspto_sync_file SET status = 'FAILED', attempts = attempts + ?, error = ?, updated_at = now()
                WHERE kind = ? AND file_name = ? AND status IN ('PENDING', 'FAILED')""",
                attempts, bounded(error, MAX_ERROR_CHARS), kind.name(), name);
    }

    /** Marks a daily file as left out on purpose, with the operator's reason; a stored file cannot be ignored. */
    public boolean ignored(String name, LocalDate dataDate, String reason, long runId) {
        int changed = jdbc.update("""
                INSERT INTO uspto_sync_file (kind, file_name, data_date, origin, status, error, first_run_id)
                VALUES ('DAILY', ?, ?, 'OFFLINE', 'IGNORED', ?, ?)
                ON CONFLICT (kind, file_name) DO UPDATE SET status = 'IGNORED', error = EXCLUDED.error, updated_at = now()
                    WHERE uspto_sync_file.status IN ('PENDING', 'FAILED', 'IGNORED')""",
                name, dataDate, bounded("ignored: " + reason, MAX_ERROR_CHARS), runId);
        return changed == 1;
    }

    // --- runs ---

    /** Marks the runs a crash left {@code RUNNING} as failed; called while holding the sync lock. */
    public int failInterruptedRuns() {
        return jdbc.update("""
                UPDATE uspto_sync_run SET status = 'FAILED', finished_at = now(), updated_at = now(), failure_reason = 'INTERRUPTED',
                    message = 'interrupted: the run ended without finishing (a crash or a stop)'
                WHERE status = 'RUNNING'""");
    }

    public long startRun(Mode mode, boolean backfile) {
        return startRun(mode, backfile, false);
    }

    public long startRun(Mode mode, boolean backfile, boolean hfCollection) {
        return jdbc.queryForObject("""
                INSERT INTO uspto_sync_run (mode, backfile, status, source_identity)
                VALUES (?, ?, 'RUNNING', ?) RETURNING id""",
                Long.class, mode.name(), backfile, hfCollection ? "USPTO_DAILY_COLLECTION" : "USPTO_XML");
    }

    void downloaded(long id) {
        jdbc.update("UPDATE uspto_sync_run SET last_successful_stage = 'DOWNLOADED', updated_at = now() WHERE id = ?", id);
    }

    void validated(long id, String digest, String revision, LocalDate watermark, String manifestHash) {
        jdbc.update("""
                UPDATE uspto_sync_run SET last_successful_stage = 'VALIDATED', input_digest = ?, source_revision = ?,
                    source_watermark = ?, manifest_sha256 = ?, updated_at = now(),
                    attempt_number = (SELECT count(*) + 1 FROM uspto_sync_run WHERE input_digest = ? AND id < ?)
                WHERE id = ?""", digest, revision, watermark, manifestHash, digest, id, id);
    }

    void converted(long id, ConvertedCheckpoint checkpoint) {
        jdbc.update("""
                UPDATE uspto_sync_run SET last_successful_stage = 'CONVERTED', output_sha256 = ?,
                    records_read = ?, records_written = ?, updated_at = now() WHERE id = ?""",
                checkpoint.sha256(), checkpoint.recordsRead(), checkpoint.recordsWritten(), id);
    }

    Optional<ConvertedCheckpoint> lastConversion(String digest) {
        return jdbc.query("""
                SELECT output_sha256, records_read, records_written FROM uspto_sync_run
                WHERE input_digest = ? AND last_successful_stage IN ('CONVERTED', 'IMPORTED')
                    AND output_sha256 IS NOT NULL AND records_read IS NOT NULL AND records_written IS NOT NULL
                ORDER BY id DESC LIMIT 1""", (rs, i) -> new ConvertedCheckpoint(trimmed(rs.getString(1)),
                rs.getLong(2), rs.getLong(3)), digest).stream().findFirst();
    }

    void imported(long id, long versionId, String version) {
        jdbc.update("""
                UPDATE uspto_sync_run SET last_successful_stage = 'IMPORTED', catalog_version_id = ?,
                    catalog_version = ?, updated_at = now() WHERE id = ?""", versionId, version, id);
    }

    public void finishRun(long id, RunStatus status, RunSummary summary) {
        jdbc.update("""
                UPDATE uspto_sync_run SET status = ?, finished_at = now(), updated_at = now(), files_added = ?, files_failed = ?, input_files = ?,
                    input_digest = coalesce(?, input_digest), records_read = coalesce(?, records_read),
                    records_written = coalesce(?, records_written), output_sha256 = coalesce(?, output_sha256),
                    catalog_version_id = coalesce(?, catalog_version_id), catalog_version = coalesce(?, catalog_version),
                    message = ?, failure_reason = CASE WHEN ? IN ('FAILED', 'BLOCKED') THEN ? ELSE NULL END
                WHERE id = ?""", status.name(), summary.filesAdded(), summary.filesFailed(), summary.inputFiles(),
                summary.inputDigest(), summary.recordsRead(), summary.recordsWritten(), summary.outputSha256(),
                summary.catalogVersionId(), summary.catalogVersion(), bounded(summary.message(), MAX_MESSAGE_CHARS),
                status.name(), bounded(summary.message(), MAX_ERROR_CHARS), id);
    }

    public Optional<Run> run(long id) {
        return jdbc.query("SELECT * FROM uspto_sync_run WHERE id = ?", RUN, id).stream().findFirst();
    }

    /** The most recent successful catalog sync, or the most recent failed or blocked attempt. */
    public Optional<Run> latestOutcome(boolean success) {
        String statuses = success ? "('ACTIVATED', 'IMPORTED', 'NO_CHANGE')" : "('FAILED', 'BLOCKED')";
        return jdbc.query("SELECT * FROM uspto_sync_run WHERE finished_at IS NOT NULL AND status IN "
                + statuses + (success ? " AND catalog_version IS NOT NULL" : "") + " ORDER BY finished_at DESC, id DESC LIMIT 1",
                RUN).stream().findFirst();
    }

    /** Aggregate operator output; omit paths, source URLs and upstream error text. */
    public void printStatus(java.io.PrintStream out) {
        jdbc.query("""
                SELECT id, status, source_identity, source_revision, source_watermark, current_date - source_watermark AS source_age_days,
                       manifest_sha256, last_successful_stage,
                       attempt_number, catalog_version, started_at, updated_at,
                       extract(epoch FROM coalesce(finished_at, now()) - started_at)::bigint AS duration_seconds,
                       failure_reason
                FROM uspto_sync_run ORDER BY id DESC LIMIT 1""", rows -> {
            var metadata = rows.getMetaData();
            for (int column = 1; column <= metadata.getColumnCount(); column++) {
                out.println(metadata.getColumnLabel(column) + "="
                        + java.util.Objects.toString(bounded(rows.getString(column), 200), "UNKNOWN"));
            }
        });
        var lastCandidate = latestOutcome(true);
        out.println("last_successful_candidate_sync=" + lastCandidate.map(Run::finishedAt)
                .map(Instant::toString).orElse("UNKNOWN"));
        out.println("last_candidate_version=" + lastCandidate.map(Run::catalogVersion).orElse("UNKNOWN"));
        var watermark = jdbc.queryForList("""
                SELECT source_watermark::text FROM uspto_sync_run WHERE source_watermark IS NOT NULL
                ORDER BY id DESC LIMIT 1""", String.class);
        out.println("last_validated_source_watermark=" + watermark.stream().findFirst().orElse("UNKNOWN"));
        out.println("last_failed_or_blocked_sync=" + latestOutcome(false).map(Run::finishedAt)
                .map(Instant::toString).orElse("UNKNOWN"));
        jdbc.query("""
                SELECT count(*) FILTER (WHERE f.status IN ('PENDING', 'FAILED')) AS missing_discovered_files,
                       coalesce(sum(greatest(f.attempts - 1, 0)), 0) AS file_retries,
                       extract(epoch FROM now() - min(r.started_at) FILTER (
                           WHERE f.status IN ('PENDING', 'FAILED')))::bigint AS oldest_pending_file_seconds
                FROM uspto_sync_file f LEFT JOIN uspto_sync_run r ON r.id = f.first_run_id""", rows -> {
            out.println("missing_discovered_files=" + rows.getLong(1));
            out.println("file_retries=" + rows.getLong(2));
            out.println("oldest_pending_file_seconds=" + java.util.Objects.toString(rows.getString(3), "UNKNOWN"));
        });
    }

    /**
     * When the latest download run that finished without failing ended: the last time the ODP key was used for real. A run
     * that the ODP refused ends {@code FAILED} and does not count (a refused key is not a key in use).
     */
    public Optional<Instant> lastDownloadRunEnd() {
        return jdbc.query("""
                SELECT max(finished_at) AS at FROM uspto_sync_run
                WHERE mode = 'DOWNLOAD' AND status IN ('ACTIVATED', 'IMPORTED', 'NO_CHANGE') AND finished_at IS NOT NULL""",
                (rs, i) -> Optional.ofNullable(instant(rs.getTimestamp("at")))).stream().findFirst()
                .flatMap(at -> at);
    }

    /** The latest run that made or reused a catalog version, still stored, from the same inputs. */
    public Optional<Run> runWithDigest(String inputDigest) {
        return jdbc.query("""
                SELECT * FROM uspto_sync_run
                WHERE input_digest = ? AND catalog_version_id IS NOT NULL AND (status IN ('ACTIVATED', 'IMPORTED', 'NO_CHANGE') OR last_successful_stage = 'IMPORTED')
                ORDER BY id DESC LIMIT 1""", RUN, inputDigest).stream().findFirst();
    }

    /**
     * The catalog versions the sync made or reused, still stored, the one a run used last first (a version reused from
     * earlier inputs keeps its old id, so the id says nothing about when it was last made).
     */
    public List<Long> catalogVersionIds() {
        return jdbc.queryForList("""
                SELECT catalog_version_id FROM uspto_sync_run WHERE catalog_version_id IS NOT NULL
                GROUP BY catalog_version_id ORDER BY max(id) DESC""", Long.class);
    }

    static String bounded(String text, int max) {
        if (text == null) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(c -> out.appendCodePoint(Character.isISOControl(c) ? ' ' : c));
        return out.length() <= max ? out.toString() : out.substring(0, max - 3) + "...";
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static String trimmed(String text) {
        return text == null ? null : text.trim();
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
