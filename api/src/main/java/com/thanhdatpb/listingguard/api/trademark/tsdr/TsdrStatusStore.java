package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The state of the TSDR status check in the database (ADR-009, "TSDR status check", V34): which marks to ask about, what the
 * USPTO answered, and the report's view of both. To choose marks it reads findings only for the serial number or source ids they
 * name, their level and the ids it counts (ADR-113): the findings of recent trademark checks, the current findings of listings
 * that are not deleted, and the findings of design checks. It never reads their text, field, snippet, SKU, file name, input hash
 * or client. It writes nothing but its own two tables; the catalog tables are only read.
 */
@Component
public class TsdrStatusStore {

    /** Keep these enums equal to the {@code CHECK} constraints of V34 and V111. */
    public enum Mode { LIVE, OFFLINE }

    /** {@code STOPPED}: a limit that lasts, or too many failures. {@code REFUSED}: the key was refused or is not proven. */
    public enum RunStatus { RUNNING, DONE, INCOMPLETE, STOPPED, REFUSED, FAILED }

    public enum Source { API, FILE }

    public enum CallResult { OK, NOT_FOUND, RATE_LIMITED, TIMEOUT, REFUSED, ERROR, UNPARSEABLE }

    public enum StatusClass { LIVE, DEAD, UNKNOWN }

    /**
     * A mark to ask about, and what names it: listings that are not deleted, design checks, and findings of recent trademark
     * checks. All three are 0 for an unmatched pick.
     */
    public record Candidate(String sourceId, String serial, String display, long listings, long designs, long checkFindings) {
    }

    /**
     * What an answer says beside the status (V111); each may be null. It is shown beside a finding the viewer may see and decides
     * nothing. The owner can be a private person, so whoever only prints this record prints no name.
     *
     * @param ownerName     the current owner as the register names them
     * @param goodsServices one line for each class: its number, {@code ": "} and its text
     */
    public record Details(String ownerName, String registrationNumber, String goodsServices) {

        public static final Details NONE = new Details(null, null, null);

        @Override
        public String toString() {
            return "Details[ownerName=" + (ownerName == null ? "none" : "(set)") + ", registrationNumber=" + registrationNumber
                    + ", goodsServices=" + (goodsServices == null ? "none" : "(set)") + "]";
        }
    }

    /** One answer (or failure) to store. */
    public record Row(String serial, Source source, CallResult result, Integer httpStatus, Integer attempts,
                      String statusCode, String statusDescription, LocalDate statusDate, StatusClass statusClass,
                      String statusMapVersion, String payloadSha256, Instant checkedAt, String error, Details details) {

        public Row(String serial, Source source, CallResult result, Integer httpStatus, Integer attempts, String statusCode,
                   String statusDescription, LocalDate statusDate, StatusClass statusClass, String statusMapVersion,
                   String payloadSha256, Instant checkedAt, String error) {
            this(serial, source, result, httpStatus, attempts, statusCode, statusDescription, statusDate, statusClass,
                    statusMapVersion, payloadSha256, checkedAt, error, Details.NONE);
        }
    }

    /** The last {@code OK} status of a serial number. Whatever decides something reads this, so it holds no {@link Details}. */
    public record Latest(String serial, String statusCode, String statusDescription, LocalDate statusDate,
                         StatusClass statusClass, Instant checkedAt) {
    }

    /** A mark that findings name, with what is known about it. */
    public record MarkReport(String sourceId, String serial, String display, String catalogStatus, long listings, long designs,
                             long checkFindings, Latest latestOk, CallResult lastResult, Instant lastCheckedAt) {
    }

    static final int MAX_ERROR_CHARS = 500;
    static final int MAX_MESSAGE_CHARS = 1000;
    static final int MAX_DESCRIPTION_CHARS = 300;
    static final int MAX_OWNER_CHARS = 300;
    static final int MAX_GOODS_CHARS = 2000;

    private static final String SERIAL_SOURCE_ID = "^uspto:[0-9]{8}$";
    private static final String SERIAL = "^[0-9]{8}$";

    /** The weight of a finding's level ({@link AuditTypes.Level}): 3 for what needs fixing first, 1 for information. */
    private static final String WEIGHT_OF_LEVEL = Stream.of(AuditTypes.Level.values())
            .map(level -> " WHEN '" + level.code() + "' THEN " + level.weight())
            .collect(Collectors.joining("", "CASE %s", " ELSE 1 END"));

    /**
     * Every finding that names a USPTO serial number, grouped by the source id of the mark: the findings of trademark checks that
     * are still retained and recent, the current findings of listings that are not deleted, and the findings of design checks
     * (the last two with no time limit: they are what a person sees today). The weight is the highest level a person sees on a
     * listing or a design; a mark that only trademark checks name has the highest risk of those (the audit of a listing stores
     * its own check with the scanner's risk, whatever level the project gave the finding).
     */
    private static final String MATCHED = """
            WITH named AS (
                SELECT sid AS source_id, CASE f.risk WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END AS weight,
                       NULL::uuid AS listing_id, NULL::uuid AS design_id, c.created_at AS seen_at
                FROM trademark_check_finding f
                JOIN trademark_check c ON c.id = f.check_id
                CROSS JOIN LATERAL unnest(f.source_ids) AS sid
                WHERE c.expires_at > ? AND c.created_at >= ? AND sid ~ '%1$s'
                UNION ALL
                SELECT 'uspto:' || lf.serial, %3$s, lf.listing_id, NULL, NULL
                FROM workspace_listing_finding lf
                JOIN workspace_listing l ON l.id = lf.listing_id AND l.client_id = lf.client_id
                WHERE l.deleted_at IS NULL AND lf.serial ~ '%2$s'
                UNION ALL
                SELECT 'uspto:' || (x.finding ->> 'serial'), %4$s, NULL, d.id, NULL
                FROM workspace_design_check d
                CROSS JOIN LATERAL jsonb_array_elements(d.findings) AS x(finding)
                WHERE x.finding ->> 'serial' ~ '%2$s'),
            matched AS (
                SELECT source_id,
                       COALESCE(max(weight) FILTER (WHERE listing_id IS NOT NULL OR design_id IS NOT NULL), max(weight)) AS weight,
                       count(DISTINCT listing_id) AS listings, count(DISTINCT design_id) AS designs,
                       count(*) FILTER (WHERE listing_id IS NULL AND design_id IS NULL) AS check_findings,
                       max(seen_at) AS last_seen
                FROM named
                GROUP BY source_id)
            """.formatted(SERIAL_SOURCE_ID, SERIAL, WEIGHT_OF_LEVEL.formatted("lf.level"),
            WEIGHT_OF_LEVEL.formatted("x.finding ->> 'level'"));

    /**
     * The marks of the served catalog by each source id they hold (an entry holds the ids of every record merged into it). One
     * pass over the version, joined to the small set of named ids, rather than one scan for each id.
     */
    private static final String ENTRY_OF_SERVED_CATALOG = """
            JOIN (SELECT sid AS source_id, x.id, x.display, x.status
                  FROM trademark_entry x CROSS JOIN LATERAL unnest(x.source_ids) AS sid
                  WHERE x.catalog_version_id = ?) e ON e.source_id = m.source_id
            """;

    /**
     * True when the job has not asked about the mark so recently that it must wait (two intervals: answered, or failed). A row of
     * a run marked as requested does not count: the judge and the alerts read only what the job stored ({@link #latestOkOfJobs}),
     * so an answer a person asked for must not keep the job from asking (ADR-113).
     */
    private static final String NOT_RECENTLY_CHECKED = """
            NOT EXISTS (SELECT 1 FROM tsdr_status t JOIN tsdr_status_run r ON r.id = t.run_id AND NOT r.requested
                        WHERE t.serial_number = substr(%s, 7)
                        AND ((t.call_result IN ('OK', 'NOT_FOUND') AND t.checked_at > ?)
                             OR (t.call_result NOT IN ('OK', 'NOT_FOUND') AND t.checked_at > ?)))
            """;

    private final JdbcTemplate jdbc;

    public TsdrStatusStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // --- runs ---

    public long startRun(Mode mode, long catalogVersionId, String catalogVersion, Instant now) {
        return jdbc.queryForObject("""
                INSERT INTO tsdr_status_run (started_at, mode, status, catalog_version_id, catalog_version)
                VALUES (?, ?, 'RUNNING', ?, ?) RETURNING id
                """, Long.class, Timestamp.from(now), mode.name(), catalogVersionId, catalogVersion);
    }

    /**
     * A LIVE run of the worker that asks what people requested on a finding (ADR-113); it chose no marks, so it names no catalog.
     * What it stores is shown, never used to decide ({@link #latestOkOfJobs}).
     */
    public long startRequestedRun(Instant now) {
        return jdbc.queryForObject("INSERT INTO tsdr_status_run (started_at, mode, status, requested) VALUES (?, 'LIVE', 'RUNNING', TRUE) "
                + "RETURNING id", Long.class, Timestamp.from(now));
    }

    public void finishRun(long runId, RunStatus status, int selected, int recorded, int failed, String message, Instant now) {
        jdbc.update("""
                UPDATE tsdr_status_run SET finished_at = ?, status = ?, selected = ?, recorded = ?, failed = ?, message = ?
                WHERE id = ?
                """, Timestamp.from(now), status.name(), selected, recorded, failed, bounded(message, MAX_MESSAGE_CHARS), runId);
    }

    // --- choosing marks ---

    /**
     * Marks of the served catalog that findings name, each once, not asked about by the job within the intervals: the highest level of a
     * finding first, then the number of listings and design checks that name the mark. Never reads what a client typed.
     */
    public List<Candidate> selectMatched(long catalogVersionId, Instant now, Instant matchedFrom, Instant answeredCutoff,
                                         Instant failedCutoff, int limit) {
        // a source id two entries of the catalog hold is one mark to ask about: the limit counts serial numbers
        String sql = MATCHED + """
                SELECT source_id, display, listings, designs, check_findings
                FROM (SELECT DISTINCT ON (m.source_id) m.*, e.display
                      FROM matched m
                """ + ENTRY_OF_SERVED_CATALOG + """
                      WHERE\s""" + NOT_RECENTLY_CHECKED.formatted("m.source_id") + """
                      ORDER BY m.source_id, e.id) picked
                ORDER BY weight DESC, listings + designs DESC, check_findings DESC, last_seen DESC NULLS LAST, source_id
                LIMIT ?
                """;
        return jdbc.query(sql, (rs, i) -> candidate(rs.getString("source_id"), rs.getString("display"), rs.getLong("listings"),
                        rs.getLong("designs"), rs.getLong("check_findings")),
                Timestamp.from(now), Timestamp.from(matchedFrom), catalogVersionId, Timestamp.from(answeredCutoff),
                Timestamp.from(failedCutoff), limit);
    }

    /** Marks of the served catalog with a USPTO serial number, in catalog order, not asked about by the job within the intervals. */
    public List<Candidate> selectUnmatched(long catalogVersionId, Instant answeredCutoff, Instant failedCutoff, int limit) {
        String sql = """
                SELECT e.sid AS source_id, e.display
                FROM (SELECT x.id, sid, x.display FROM trademark_entry x CROSS JOIN LATERAL unnest(x.source_ids) AS sid
                      WHERE x.catalog_version_id = ?) e
                WHERE e.sid ~ '%s' AND\s""".formatted(SERIAL_SOURCE_ID)
                + NOT_RECENTLY_CHECKED.formatted("e.sid") + """
                ORDER BY e.id, e.sid
                LIMIT ?
                """;
        return jdbc.query(sql, (rs, i) -> candidate(rs.getString("source_id"), rs.getString("display"), 0, 0, 0),
                catalogVersionId, Timestamp.from(answeredCutoff), Timestamp.from(failedCutoff), limit);
    }

    private static Candidate candidate(String sourceId, String display, long listings, long designs, long checkFindings) {
        return new Candidate(sourceId, sourceId.substring("uspto:".length()), display, listings, designs, checkFindings);
    }

    // --- answers ---

    public void insert(long runId, Row row) {
        jdbc.update("""
                INSERT INTO tsdr_status (run_id, serial_number, source, call_result, http_status, attempts, status_code,
                    status_description, status_date, status_class, status_map_version, payload_sha256, checked_at, error,
                    owner_name, registration_number, goods_services)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, runId, row.serial(), row.source().name(), row.result().name(), row.httpStatus(), row.attempts(),
                row.statusCode(), bounded(row.statusDescription(), MAX_DESCRIPTION_CHARS),
                row.statusDate() == null ? null : java.sql.Date.valueOf(row.statusDate()),
                row.statusClass() == null ? null : row.statusClass().name(), row.statusMapVersion(), row.payloadSha256(),
                Timestamp.from(row.checkedAt()), bounded(row.error(), MAX_ERROR_CHARS),
                bounded(row.details().ownerName(), MAX_OWNER_CHARS), row.details().registrationNumber(),
                bounded(row.details().goodsServices(), MAX_GOODS_CHARS));
    }

    /** True when this serial number already has a stored file with this SHA-256 (the same file is not read twice). */
    public boolean hasFile(String serial, String sha256) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM tsdr_status WHERE serial_number = ? AND source = 'FILE' AND payload_sha256 = ?",
                Integer.class, serial, sha256);
        return count != null && count > 0;
    }

    /** When the TSDR was last asked, by the job or by the worker of the on-demand check: the next call keeps its distance. */
    public Optional<Instant> lastCallAt() {
        return jdbc.query("SELECT checked_at FROM tsdr_status WHERE source = 'API' ORDER BY id DESC LIMIT 1",
                (rs, i) -> rs.getTimestamp("checked_at").toInstant()).stream().findFirst();
    }

    /** True when the USPTO answered about this serial number (a status, or "not found") at or after {@code since}. */
    public boolean answeredSince(String serial, Instant since) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM tsdr_status WHERE serial_number = ? "
                + "AND call_result IN ('OK', 'NOT_FOUND') AND checked_at >= ?)", Boolean.class, serial, Timestamp.from(since)));
    }

    // --- reading ---

    /** The last {@code OK} status of each of these serial numbers, to show; a serial number never answered is absent. */
    public Map<String, Latest> latestOk(Collection<String> serials) {
        return latestOk(serials, "");
    }

    /**
     * Like {@link #latestOk}, from the answers of the {@code tsdr-status} job only. Whatever decides something (the evidence of
     * the LLM judge, the date of an alert) reads this: a status a person asked for is shown and changes no level (ADR-113).
     */
    public Map<String, Latest> latestOkOfJobs(Collection<String> serials) {
        return latestOk(serials, "AND run_id IN (SELECT r.id FROM tsdr_status_run r WHERE NOT r.requested)");
    }

    private Map<String, Latest> latestOk(Collection<String> serials, String condition) {
        if (serials.isEmpty()) {
            return Map.of();
        }
        Map<String, Latest> latest = new LinkedHashMap<>();
        jdbc.query(con -> {
            var statement = con.prepareStatement("""
                    SELECT DISTINCT ON (serial_number) serial_number, status_code, status_description, status_date,
                           status_class, checked_at
                    FROM tsdr_status
                    WHERE call_result = 'OK' AND serial_number = ANY (?) %s
                    ORDER BY serial_number, checked_at DESC, id DESC
                    """.formatted(condition));
            statement.setArray(1, con.createArrayOf("varchar", serials.toArray(String[]::new)));
            return statement;
        }, (ResultSet rs) -> {
            Latest row = latest(rs, "checked_at");
            latest.put(row.serial(), row);
        });
        return latest;
    }

    /** Every mark of the served catalog that findings name, with its last OK status and its last try. */
    public List<MarkReport> matchedMarks(long catalogVersionId, Instant now, Instant matchedFrom) {
        String sql = MATCHED + """
                SELECT m.source_id, e.display, e.status AS catalog_status, m.listings, m.designs, m.check_findings,
                       ok.serial_number AS ok_serial, ok.status_code, ok.status_description, ok.status_date, ok.status_class,
                       ok.checked_at AS ok_checked_at, last.call_result AS last_result, last.checked_at AS last_checked_at
                FROM matched m
                """ + ENTRY_OF_SERVED_CATALOG + """
                LEFT JOIN LATERAL (SELECT * FROM tsdr_status t WHERE t.serial_number = substr(m.source_id, 7)
                                   AND t.call_result = 'OK' ORDER BY t.checked_at DESC, t.id DESC LIMIT 1) ok ON true
                LEFT JOIN LATERAL (SELECT call_result, checked_at FROM tsdr_status t
                                   WHERE t.serial_number = substr(m.source_id, 7)
                                   ORDER BY t.checked_at DESC, t.id DESC LIMIT 1) last ON true
                ORDER BY m.weight DESC, m.listings + m.designs DESC, m.check_findings DESC, m.source_id
                """;
        Map<String, MarkReport> marks = new LinkedHashMap<>();
        jdbc.query(sql, (ResultSet rs) -> {
            String sourceId = rs.getString("source_id");
            Latest ok = rs.getString("ok_serial") == null ? null : new Latest(rs.getString("ok_serial"),
                    rs.getString("status_code"), rs.getString("status_description"), date(rs.getDate("status_date")),
                    StatusClass.valueOf(rs.getString("status_class")), rs.getTimestamp("ok_checked_at").toInstant());
            marks.putIfAbsent(sourceId, new MarkReport(sourceId, sourceId.substring("uspto:".length()), rs.getString("display"),
                    rs.getString("catalog_status"), rs.getLong("listings"), rs.getLong("designs"), rs.getLong("check_findings"), ok,
                    rs.getString("last_result") == null ? null : CallResult.valueOf(rs.getString("last_result")),
                    rs.getTimestamp("last_checked_at") == null ? null : rs.getTimestamp("last_checked_at").toInstant()));
        }, Timestamp.from(now), Timestamp.from(matchedFrom), catalogVersionId);
        return List.copyOf(marks.values());
    }

    /**
     * The status each of these serial numbers had when the job last wrote a report before the run {@code runId}: its last
     * {@code OK} answer of that time, whoever asked for it, or its first {@code OK} answer when it had none yet. Runs never
     * overlap (one lock), so their ids are in the order of time.
     */
    public Map<String, Latest> okAtLastReport(Collection<String> serials, long runId) {
        if (serials.isEmpty()) {
            return Map.of();
        }
        Map<String, Latest> before = new LinkedHashMap<>();
        jdbc.query(con -> {
            var statement = con.prepareStatement("""
                    SELECT DISTINCT ON (serial_number) serial_number, status_code, status_description, status_date, status_class,
                           checked_at
                    FROM (SELECT t.*, t.run_id <= COALESCE((SELECT max(r.id) FROM tsdr_status_run r
                                 WHERE r.id < ? AND NOT r.requested AND r.status NOT IN ('RUNNING', 'FAILED')), 0) AS reported
                          FROM tsdr_status t
                          WHERE t.call_result = 'OK' AND t.serial_number = ANY (?)) answers
                    ORDER BY serial_number, reported DESC, CASE WHEN reported THEN checked_at END DESC,
                             CASE WHEN reported THEN id END DESC, checked_at, id
                    """);
            statement.setLong(1, runId);
            statement.setArray(2, con.createArrayOf("varchar", serials.toArray(String[]::new)));
            return statement;
        }, (ResultSet rs) -> {
            Latest row = latest(rs, "checked_at");
            before.put(row.serial(), row);
        });
        return before;
    }

    private static Latest latest(ResultSet rs, String checkedColumn) throws SQLException {
        return new Latest(rs.getString("serial_number"), rs.getString("status_code"), rs.getString("status_description"),
                date(rs.getDate("status_date")), StatusClass.valueOf(rs.getString("status_class")),
                rs.getTimestamp(checkedColumn).toInstant());
    }

    private static LocalDate date(java.sql.Date date) {
        return date == null ? null : date.toLocalDate();
    }

    static String bounded(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.codePointCount(0, text.length()) <= max ? text : text.substring(0, text.offsetByCodePoints(0, max));
    }
}
