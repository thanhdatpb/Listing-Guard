package com.thanhdatpb.listingguard.api.workspace.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Fills the fingerprint of verdicts that were given before there was one (ADR-127). It does so only where the check the verdict was given on is still the stored one
 * and the listing still has the text that was checked: the finding at its place is then the very one the person judged. Every other row is left as it is; nothing
 * is guessed. What is read is read in one statement, so it is of one moment, and a verdict that was given again in the meantime is not touched.
 */
final class VerdictFingerprints {

    private static final String READ = """
            SELECT v.id AS verdict_id, l.id AS listing_id, l.fields::text AS fields, l.data::text AS data, l.design_text, f.*
            FROM workspace_finding_verdict v
            JOIN workspace_listing_audit a ON a.listing_id = v.listing_id AND a.client_id = v.client_id AND a.input_hash = v.input_hash
                AND a.analysis_version = v.analysis_version
            JOIN workspace_listing l ON l.id = a.listing_id AND l.client_id = a.client_id AND l.version = a.listing_version
            JOIN workspace_listing_finding f ON f.listing_id = v.listing_id AND f.client_id = v.client_id AND f.position = v.finding_position
                AND f.pack = v.pack_id AND f.rule_id = v.rule_id
            WHERE v.fingerprint IS NULL AND""";
    private static final TypeReference<Map<String, String>> COLUMNS = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    VerdictFingerprints(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One verdict and what it is about, null when the finding cannot be told from another. */
    private record Filled(long id, String fingerprint) {
    }

    /** Fills those of one listing. */
    void ofListing(UUID clientId, UUID listingId) {
        write(jdbc.query(READ + " v.client_id = ? AND v.listing_id = ?", this::filled, clientId, listingId));
    }

    /**
     * Fills the next ones of every client, at most {@code limit}.
     *
     * @param after the row the last call ended with, 0 to begin
     * @return the row to go on after, 0 when there is none left
     */
    long next(long after, int limit) {
        List<Filled> rows = jdbc.query(READ + " v.id > ? ORDER BY v.id LIMIT ?", this::filled, after, limit);
        write(rows);
        return rows.isEmpty() ? 0 : rows.get(rows.size() - 1).id();
    }

    private void write(List<Filled> rows) {
        List<Object[]> known = rows.stream().filter(row -> row.fingerprint() != null).map(row -> new Object[] {row.fingerprint(), row.id()}).toList();
        if (!known.isEmpty()) {
            jdbc.batchUpdate("UPDATE workspace_finding_verdict SET fingerprint = ? WHERE id = ? AND fingerprint IS NULL", known);
        }
    }

    private Filled filled(ResultSet rs, int n) throws SQLException {
        StoredFinding finding = new StoredFinding(rs.getLong("id"), rs.getInt("position"), rs.getString("pack"), rs.getString("rule_id"),
                Level.of(rs.getString("level")).orElseThrow(), Source.valueOf(rs.getString("source")), rs.getString("field"), (Integer) rs.getObject("span_start"),
                (Integer) rs.getObject("span_end"), rs.getString("mark"), rs.getString("serial"), rs.getString("catalog_version"),
                rs.getObject("watchlist_entry", UUID.class), rs.getString("tsdr_url"), rs.getString("message"), rs.getString("suggestion"), rs.getBoolean("is_new"),
                rs.getObject("asset_id", UUID.class), rs.getString("about"));
        try {
            return new Filled(rs.getLong("verdict_id"), new FindingFingerprints(rs.getObject("listing_id", UUID.class), mapper.readTree(rs.getString("fields")),
                    mapper.readValue(rs.getString("data"), COLUMNS), rs.getString("design_text")).of(finding).orElse(null));
        } catch (JsonProcessingException e) {
            throw new SQLException("The stored content of a listing could not be read.", e);
        }
    }
}
