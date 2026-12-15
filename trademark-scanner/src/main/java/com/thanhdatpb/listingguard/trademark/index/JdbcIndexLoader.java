package com.thanhdatpb.listingguard.trademark.index;

import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads the index from PostgreSQL by import_id (ADR-095 Step 3; in-memory-index-design.v1.md).
 *
 * <p>The loader reads a simple mark tail schema that the weekly import keeps up to date:
 * <pre>
 *   CREATE TABLE trademark_mark (
 *     record_id INT PRIMARY KEY,
 *     mark_text TEXT NOT NULL,
 *     import_id BIGINT NOT NULL);
 *   CREATE TABLE trademark_mark_tombstone (
 *     record_id INT PRIMARY KEY,
 *     import_id BIGINT NOT NULL);
 * </pre>
 *
 * <p>The base index is built from every mark with {@code import_id <= maxImportId}; the delta overlay
 * holds everything after that: added marks, and tombstones for removed marks and for the old record id
 * of a changed mark (its new record id arrives as an added mark). Queries combine base + overlay -
 * tombstones until the next off-peak rebuild folds the delta into a new snapshot.
 */
public final class JdbcIndexLoader {

    public static final String MARK_TABLE = "trademark_mark";
    public static final String TOMBSTONE_TABLE = "trademark_mark_tombstone";

    private static final String BASE_QUERY =
            "SELECT record_id, mark_text FROM " + MARK_TABLE + " WHERE import_id <= ? ORDER BY record_id";
    private static final String DELTA_MARK_QUERY =
            "SELECT record_id, mark_text FROM " + MARK_TABLE + " WHERE import_id > ? ORDER BY record_id";
    private static final String DELTA_TOMBSTONE_QUERY =
            "SELECT record_id FROM " + TOMBSTONE_TABLE + " WHERE import_id > ? ORDER BY record_id";

    private JdbcIndexLoader() {
    }

    /**
     * Builds the immutable base index from all marks up to and including {@code maxImportId}.
     * Autocommit is off during the read and only the needed columns are selected.
     */
    public static FuzzyTrademarkIndex loadBase(Connection connection, long maxImportId, TextNormalizer normalizer)
            throws SQLException {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        boolean autocommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (PreparedStatement ps = connection.prepareStatement(BASE_QUERY)) {
            ps.setLong(1, maxImportId);
            ps.setFetchSize(10_000);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int recordId = rs.getInt(1);
                    String markText = rs.getString(2);
                    builder.addMark(recordId, normalizer.tokenTexts(markText));
                }
            }
        } finally {
            connection.setAutoCommit(autocommit);
        }
        return builder.build(maxImportId);
    }

    /**
     * Loads the weekly delta after {@code afterImportId}: added marks and tombstones (removed or
     * replaced records). The overlay's import id is the highest import_id seen in the delta.
     */
    public static FuzzyTrademarkIndex.DeltaOverlay loadDelta(Connection connection, long afterImportId,
                                                              TextNormalizer normalizer) throws SQLException {
        List<Integer> tombstoned = new ArrayList<>();
        List<int[]> added = new ArrayList<>();       // {recordId}
        List<List<String>> addedTokens = new ArrayList<>();
        long maxImportId = afterImportId;

        try (Statement st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT COALESCE(MAX(import_id), " + afterImportId + ") FROM " + MARK_TABLE
                            + " WHERE import_id > " + afterImportId)) {
                if (rs.next()) {
                    maxImportId = Math.max(maxImportId, rs.getLong(1));
                }
            }
        }
        try (PreparedStatement ps = connection.prepareStatement(DELTA_TOMBSTONE_QUERY)) {
            ps.setLong(1, afterImportId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    tombstoned.add(rs.getInt(1));
                }
            }
        }
        try (PreparedStatement ps = connection.prepareStatement(DELTA_MARK_QUERY)) {
            ps.setLong(1, afterImportId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int recordId = rs.getInt(1);
                    String markText = rs.getString(2);
                    added.add(new int[]{recordId});
                    addedTokens.add(normalizer.tokenTexts(markText));
                }
            }
        }

        FuzzyTrademarkIndex.DeltaOverlay delta = new FuzzyTrademarkIndex.DeltaOverlay(maxImportId);
        for (int recordId : tombstoned) {
            delta.removeMark(recordId);
        }
        for (int i = 0; i < added.size(); i++) {
            delta.addMarkTokens(added.get(i)[0], addedTokens.get(i));
        }
        return delta;
    }
}
