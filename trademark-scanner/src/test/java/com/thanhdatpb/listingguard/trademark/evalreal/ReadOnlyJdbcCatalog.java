package com.thanhdatpb.listingguard.trademark.evalreal;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.DistinctivenessSignals;
import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The reads of {@code PostgresTrademarkCatalog} (api module) on a plain JDBC connection, so the old
 * scanner is measured with the candidate retrieval production uses. The caller owns the connection
 * and its read-only transaction.
 */
final class ReadOnlyJdbcCatalog implements TrademarkCatalog {

    private static final String COLUMNS = "e.normalized, e.display, e.nice_classes, e.status, e.common_word, "
            + "e.source_ids, e.distinctiveness, e.drawing_code, e.register";

    private final Connection connection;
    private final long versionId;
    private final String version;

    ReadOnlyJdbcCatalog(Connection connection, long versionId, String version) {
        this.connection = connection;
        this.versionId = versionId;
        this.version = version;
    }

    @Override
    public String version() {
        return version;
    }

    /** As the server reads them (ADR-134): empty when the version was not counted. */
    @Override
    public Optional<Set<String>> commonMarkWords(int minMarks) {
        try (PreparedStatement statement = connection.prepareStatement("SELECT w.word FROM trademark_catalog_word_count c "
                + "LEFT JOIN trademark_catalog_word w ON w.catalog_version_id = c.catalog_version_id AND w.marks >= ? WHERE c.catalog_version_id = ?")) {
            statement.setInt(1, minMarks);
            statement.setLong(2, versionId);
            try (ResultSet rs = statement.executeQuery()) {
                boolean counted = false;
                Set<String> words = new HashSet<>();
                while (rs.next()) {
                    counted = true;
                    if (rs.getString(1) != null) {
                        words.add(rs.getString(1));
                    }
                }
                return counted ? Optional.of(words) : Optional.empty();
            }
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    @Override
    public Map<String, CatalogMark> findExact(Collection<String> normalizedForms) {
        Map<String, CatalogMark> found = new LinkedHashMap<>();
        if (normalizedForms.isEmpty()) {
            return found;
        }
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + COLUMNS
                + " FROM trademark_entry e WHERE e.catalog_version_id = ? AND e.normalized = ANY (?)"
                + " ORDER BY e.normalized COLLATE \"C\"")) {
            statement.setLong(1, versionId);
            statement.setArray(2, connection.createArrayOf("text", normalizedForms.toArray()));
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    CatalogMark mark = mark(rs);
                    found.put(mark.normalized(), mark);
                }
            }
            return found;
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    @Override
    public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> normalizedForms, double threshold) {
        Map<String, List<CatalogMark>> candidates = new LinkedHashMap<>();
        if (normalizedForms.isEmpty()) {
            return candidates;
        }
        try {
            try (PreparedStatement settings = connection.prepareStatement(
                    "SELECT set_config('pg_trgm.similarity_threshold', ?, true), "
                            + "set_config('plan_cache_mode', 'force_custom_plan', true), set_config('enable_seqscan', 'off', true), "
                            + "set_config('jit', 'off', true)")) {
                settings.setString(1, BigDecimal.valueOf(threshold).toPlainString());
                settings.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement("SELECT f.form, " + COLUMNS
                    + " FROM unnest(?::text[]) AS f(form)"
                    + " JOIN trademark_entry e ON e.catalog_version_id = ? AND e.normalized % f.form"
                    + " ORDER BY f.form COLLATE \"C\", e.normalized COLLATE \"C\"")) {
                statement.setArray(1, connection.createArrayOf("text", normalizedForms.toArray()));
                statement.setLong(2, versionId);
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        candidates.computeIfAbsent(rs.getString("form"), form -> new ArrayList<>()).add(mark(rs));
                    }
                }
            }
            return candidates;
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    private static CatalogMark mark(ResultSet rs) throws SQLException {
        List<String> sourceIds = new ArrayList<>();
        for (Object value : (Object[]) rs.getArray("source_ids").getArray()) {
            sourceIds.add((String) value);
        }
        String register = rs.getString("register");
        return new CatalogMark(rs.getString("normalized"), rs.getString("display"),
                RealCatalogEval.classes(rs.getArray("nice_classes")), MarkStatus.valueOf(rs.getString("status")),
                rs.getBoolean("common_word"), sourceIds, DistinctivenessSignals.fromJson(rs.getString("distinctiveness")),
                rs.getObject("drawing_code", Integer.class), register == null ? null : MarkRegister.valueOf(register));
    }

    /** The SQL state only: a driver message can quote row values, and no catalog row may leave the database. */
    private static IllegalStateException failure(SQLException e) {
        return new IllegalStateException("catalog query failed, SQL state " + e.getSQLState());
    }
}
