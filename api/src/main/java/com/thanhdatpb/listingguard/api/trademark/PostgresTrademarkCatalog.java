package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogLookupLimitException;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.DistinctivenessSignals;
import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import java.math.BigDecimal;
import java.sql.Array;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link TrademarkCatalog} over the {@code trademark_entry} rows of one catalog version (ADR-009). It only reads, and
 * only that version. The check path makes no network call.
 *
 * <p>{@link #fuzzyCandidates} sets the candidate threshold with {@code set_config('pg_trgm.similarity_threshold', t,
 * true)} inside its own transaction and then uses the {@code %} operator, so the threshold is the ruleset's, never the
 * session's: the local setting ends with the transaction and leaves the connection as it was (it also asks for a plan made for the values of the
 * query, {@code plan_cache_mode = force_custom_plan}, so a prepared statement never keeps a generic plan that scans the catalog, and for no sequential
 * scan: with many forms PostgreSQL may still choose one, ADR-140). Many forms go in one
 * query ({@code unnest}). Results are ordered by form, then by mark in binary order, which is the order of
 * {@code InMemoryTrademarkCatalog}.
 */
public final class PostgresTrademarkCatalog implements TrademarkCatalog {

    private static final String COLUMNS = "e.normalized, e.display, e.nice_classes, e.status, e.common_word, e.source_ids, e.distinctiveness, e.drawing_code, e.register";
    private static final int LARGE_EXACT_BATCH = 1024;
    private static final String ARRAY_EXACT = "SELECT " + COLUMNS + " FROM trademark_entry e WHERE e.catalog_version_id = ? "
            + "AND e.normalized = ANY (?) ORDER BY e.normalized COLLATE \"C\"";
    // PostgreSQL 16's generic ANY plan spends substantially more time on large key arrays.
    // Give the planner a point lookup on the generation/normalized index for each distinct form.
    // OFFSET 0 prevents flattening into a join that can scan the entire generation.
    private static final String INDEXED_EXACT = """
            WITH requested AS (SELECT ?::bigint AS generation, ?::text[] AS forms)
            SELECT hit.* FROM requested
            CROSS JOIN LATERAL (SELECT DISTINCT form FROM unnest(requested.forms) AS forms(form)) f
            CROSS JOIN LATERAL (
                SELECT %s FROM trademark_entry e
                WHERE e.catalog_version_id = requested.generation AND e.normalized = f.form OFFSET 0
            ) hit ORDER BY hit.normalized COLLATE "C"
            """.formatted(COLUMNS);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final long catalogVersionId;
    private final String version;
    private final boolean distinctiveness;

    public PostgresTrademarkCatalog(JdbcTemplate jdbc, TransactionTemplate transactions, long catalogVersionId,
                                    String version) {
        this(jdbc, transactions, catalogVersionId, version, true);
    }

    PostgresTrademarkCatalog(JdbcTemplate jdbc, TransactionTemplate transactions, long catalogVersionId,
                             String version, boolean distinctiveness) {
        this.distinctiveness = distinctiveness;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.catalogVersionId = catalogVersionId;
        this.version = version;
    }

    @Override
    public boolean mayHaveDistinctiveness() {
        return distinctiveness;
    }

    @Override
    public String version() {
        return version;
    }

    /** The stored counts of this version (ADR-134); empty while it was not counted. */
    @Override
    public Optional<Set<String>> commonMarkWords(int minMarks) {
        Set<String> words = new HashSet<>();
        boolean[] counted = {false};
        // one row without a word says that the version was counted and no word of it reaches the limit
        jdbc.query("SELECT w.word FROM trademark_catalog_word_count c LEFT JOIN trademark_catalog_word w "
                        + "ON w.catalog_version_id = c.catalog_version_id AND w.marks >= ? WHERE c.catalog_version_id = ?",
                rs -> {
                    counted[0] = true;
                    String word = rs.getString(1);
                    if (word != null) {
                        words.add(word);
                    }
                }, minMarks, catalogVersionId);
        return counted[0] ? Optional.of(words) : Optional.empty();
    }

    @Override
    public Map<String, CatalogMark> findExact(Collection<String> normalizedForms) {
        return normalizedForms.size() >= LARGE_EXACT_BATCH
                ? exact(normalizedForms, INDEXED_EXACT) : findExactUsingArray(normalizedForms);
    }

    Map<String, CatalogMark> findExactUsingArray(Collection<String> normalizedForms) {
        return exact(normalizedForms, ARRAY_EXACT);
    }

    private Map<String, CatalogMark> exact(Collection<String> normalizedForms, String statement) {
        Map<String, CatalogMark> found = new LinkedHashMap<>();
        if (normalizedForms.isEmpty()) {
            return found;
        }
        jdbc.query(statement,
                ps -> {
                    ps.setLong(1, catalogVersionId);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", normalizedForms.toArray()));
                },
                rs -> {
                    CatalogMark mark = mark(rs);
                    found.put(mark.normalized(), mark);
                });
        return found;
    }

    @Override
    public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> normalizedForms,
                                                           double candidateThreshold) {
        return fuzzyCandidates(normalizedForms, candidateThreshold, 0);
    }

    @Override
    public Map<String, List<CatalogMark>> fuzzyBatchCandidates(Collection<String> forms, double threshold, int candidateBudget) {
        return fuzzyCandidates(forms, threshold, candidateBudget);
    }

    private Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> normalizedForms, double candidateThreshold,
                                                           int candidateBudget) {
        Map<String, List<CatalogMark>> candidates = new LinkedHashMap<>();
        if (normalizedForms.isEmpty()) {
            return candidates;
        }
        transactions.executeWithoutResult(status -> {
            // plan_cache_mode: the driver turns a statement it ran five times into a server-side prepared one, and PostgreSQL may then keep a generic plan that
            // cannot know how rare a trigram match is: the lookup became a scan of the catalog (measured, ADR-068: 3 s a test of a listing at 50,000 marks, 0.1 s
            // with a plan made for the values). enable_seqscan: after an import the planner still chose a parallel scan of the catalog for a listing's many
            // forms (ADR-140: 9 s a listing at 1.4 million marks, 0.4 s through the trigram index). Local to this transaction, like the threshold; the result
            // of the query is the same either way. jit: where a scan is left as the only way, its penalty makes the plan look so dear that PostgreSQL
            // compiles every query (48 ms and more, against under 1 ms)
            jdbc.queryForObject("SELECT set_config('pg_trgm.similarity_threshold', ?, true) || set_config('plan_cache_mode', 'force_custom_plan', true) "
                            + "|| set_config('enable_seqscan', 'off', true) || set_config('jit', 'off', true)", String.class,
                    BigDecimal.valueOf(candidateThreshold).toPlainString());
            int[] count = {0};
            jdbc.query("SELECT f.form, " + COLUMNS + " FROM unnest(?::text[]) AS f(form) "
                            + "JOIN trademark_entry e ON e.catalog_version_id = ? AND e.normalized % f.form "
                            + "ORDER BY f.form COLLATE \"C\", e.normalized COLLATE \"C\""
                            + (candidateBudget > 0 ? " LIMIT ?" : ""),
                    ps -> {
                        ps.setArray(1, ps.getConnection().createArrayOf("text", normalizedForms.toArray()));
                        ps.setLong(2, catalogVersionId);
                        if (candidateBudget > 0) {
                            ps.setInt(3, candidateBudget + 1);
                        }
                    },
                    rs -> {
                        if (candidateBudget > 0 && ++count[0] > candidateBudget) {
                            throw new CatalogLookupLimitException();
                        }
                        candidates.computeIfAbsent(rs.getString("form"), form -> new ArrayList<>()).add(mark(rs));
                    });
        });
        return candidates;
    }

    private static CatalogMark mark(ResultSet rs) throws SQLException {
        Array classes = rs.getArray("nice_classes");
        List<Integer> niceClasses = new ArrayList<>();
        for (Object value : (Object[]) classes.getArray()) {
            niceClasses.add(((Number) value).intValue());
        }
        List<String> sourceIds = new ArrayList<>();
        for (Object value : (Object[]) rs.getArray("source_ids").getArray()) {
            sourceIds.add((String) value);
        }
        Integer drawingCode = rs.getObject("drawing_code", Integer.class);
        String regText = rs.getString("register");
        MarkRegister register = regText == null ? null : MarkRegister.valueOf(regText);
        return new CatalogMark(rs.getString("normalized"), rs.getString("display"), niceClasses,
                MarkStatus.valueOf(rs.getString("status")), rs.getBoolean("common_word"), sourceIds,
                DistinctivenessSignals.fromJson(rs.getString("distinctiveness")), drawingCode, register);
    }
}
