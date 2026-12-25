package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * In how many different marks of several words each word of a catalog version stands (ADR-134, V118). A version is counted once, at its import or its
 * activation, or by {@code admin catalog word-counts}; a check only reads the stored counts.
 */
final class CatalogWordCounts {

    // one statement, so that a version is counted in full or not at all; a second caller finds the marker and writes nothing
    private static final String COUNT = """
            WITH marker AS (
                INSERT INTO trademark_catalog_word_count (catalog_version_id) VALUES (?)
                ON CONFLICT DO NOTHING RETURNING catalog_version_id
            )
            INSERT INTO trademark_catalog_word (catalog_version_id, word, marks)
            SELECT m.catalog_version_id, w.word, count(*)
            FROM marker m
            JOIN trademark_entry e ON e.catalog_version_id = m.catalog_version_id AND strpos(e.normalized, ' ') > 0
            CROSS JOIN LATERAL (SELECT DISTINCT t.word FROM unnest(string_to_array(e.normalized, ' ')) AS t(word) WHERE t.word <> '') w
            GROUP BY m.catalog_version_id, w.word
            HAVING count(*) >= ?""";

    private CatalogWordCounts() {
    }

    /** Whether the words of this version were counted. */
    static boolean counted(JdbcTemplate jdbc, long catalogVersionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM trademark_catalog_word_count WHERE catalog_version_id = ?)",
                Boolean.class, catalogVersionId));
    }

    /**
     * Counts the words of this version, unless that was done before.
     *
     * @return the number of words that stand in at least {@link TrademarkCatalog#COUNTED_FROM_MARKS} marks, or 0 when the version was counted before
     */
    static int count(JdbcTemplate jdbc, long catalogVersionId) {
        return counted(jdbc, catalogVersionId) ? 0 : jdbc.update(COUNT, catalogVersionId, TrademarkCatalog.COUNTED_FROM_MARKS);
    }
}
