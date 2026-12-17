package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.trademark.catalog.CompositeFamousEntityLookup;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntityLookup;
import com.thanhdatpb.listingguard.trademark.catalog.MarkBundleSignals;
import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import com.thanhdatpb.listingguard.trademark.catalog.RiskSignalLookup;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Batch PostgreSQL reader for enriched USPTO &amp; Wikidata bundle tables (V86/V87, ADR-092/093).
 * Reads per normalized mark form using array parameters ({@code = ANY (?)}) to avoid per-finding N+1 queries.
 */
public final class PostgresRiskSignalLookup implements RiskSignalLookup {

    private final JdbcTemplate jdbc;
    private final long bundleId;
    private final String bundleVersion;
    private final FamousEntityLookup famousLookup;

    public PostgresRiskSignalLookup(JdbcTemplate jdbc, long bundleId, String bundleVersion) {
        this(jdbc, bundleId, bundleVersion, FamousEntityLookup.EMPTY);
    }

    public PostgresRiskSignalLookup(
            JdbcTemplate jdbc, long bundleId, String bundleVersion, FamousEntityLookup packagedFamousEntities) {
        this.jdbc = jdbc;
        this.bundleId = bundleId;
        this.bundleVersion = bundleVersion;
        this.famousLookup = new CompositeFamousEntityLookup(List.of(
                new PostgresFamousEntityLookup(jdbc, bundleId), packagedFamousEntities));
    }

    @Override
    public String bundleVersion() {
        return bundleVersion;
    }

    @Override
    public Map<String, MarkBundleSignals> findSignals(Collection<String> normalizedMarks) {
        Map<String, MarkBundleSignals> result = new LinkedHashMap<>();
        if (normalizedMarks == null || normalizedMarks.isEmpty()) {
            return result;
        }
        Set<String> forms = new LinkedHashSet<>(normalizedMarks);
        String[] formArray = forms.toArray(String[]::new);

        Map<String, TextStatsRow> statsByNorm = new HashMap<>();
        jdbc.query("""
                SELECT normalized, live_serial_count, distinct_owner_count, dictionary_word, word_zipf
                FROM tm_text_stats
                WHERE bundle_id = ? AND normalized = ANY (?)""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", formArray));
                },
                rs -> {
                    statsByNorm.put(rs.getString("normalized"), new TextStatsRow(
                            rs.getObject("live_serial_count", Integer.class),
                            rs.getObject("distinct_owner_count", Integer.class),
                            rs.getObject("dictionary_word", Boolean.class),
                            rs.getObject("word_zipf", Double.class)));
                });

        Map<String, SerialAgg> serialAggByNorm = new HashMap<>();
        Map<String, String> serialToNorm = new HashMap<>();
        List<String> serials = new ArrayList<>();
        jdbc.query("""
                SELECT serial_no, normalized, drawing_code, register
                FROM tm_serial_meta
                WHERE bundle_id = ? AND normalized = ANY (?)""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", formArray));
                },
                rs -> {
                    String serial = rs.getString("serial_no");
                    String norm = rs.getString("normalized");
                    serialToNorm.put(serial, norm);
                    serials.add(serial);
                    SerialAgg agg = serialAggByNorm.computeIfAbsent(norm, k -> new SerialAgg());
                    Integer draw = rs.getObject("drawing_code", Integer.class);
                    if (draw != null) {
                        agg.drawingCodes.add(draw);
                    }
                    String reg = rs.getString("register");
                    if (reg != null) {
                        agg.registers.add(MarkRegister.valueOf(reg));
                    }
                });

        Map<String, Set<String>> disclaimedByNorm = new HashMap<>();
        Map<String, Integer> maxPortfolioByNorm = new HashMap<>();
        if (!serials.isEmpty()) {
            String[] serialArray = serials.toArray(String[]::new);
            jdbc.query("""
                    SELECT serial_no, disclaimed_text
                    FROM tm_disclaimer
                    WHERE bundle_id = ? AND serial_no = ANY (?)""",
                    ps -> {
                        ps.setLong(1, bundleId);
                        ps.setArray(2, ps.getConnection().createArrayOf("text", serialArray));
                    },
                    rs -> {
                        String norm = serialToNorm.get(rs.getString("serial_no"));
                        if (norm != null) {
                            Set<String> tokens = disclaimedByNorm.computeIfAbsent(norm, k -> new LinkedHashSet<>());
                            for (String part : rs.getString("disclaimed_text").toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
                                if (!part.isEmpty()) {
                                    tokens.add(part);
                                }
                            }
                        }
                    });

            jdbc.query("""
                    SELECT o.serial_no, os.live_portfolio_size
                    FROM tm_owner o
                    JOIN tm_owner_stats os ON os.bundle_id = o.bundle_id AND os.owner_id = o.owner_id
                    WHERE o.bundle_id = ? AND o.serial_no = ANY (?)""",
                    ps -> {
                        ps.setLong(1, bundleId);
                        ps.setArray(2, ps.getConnection().createArrayOf("text", serialArray));
                    },
                    rs -> {
                        String norm = serialToNorm.get(rs.getString("serial_no"));
                        if (norm != null) {
                            int size = rs.getInt("live_portfolio_size");
                            maxPortfolioByNorm.merge(norm, size, Math::max);
                        }
                    });
        }

        Map<String, List<FamousEntity>> famousByForm = famousLookup.findByNormalizedForms(forms);

        for (String form : forms) {
            TextStatsRow st = statsByNorm.get(form);
            SerialAgg agg = serialAggByNorm.get(form);
            Set<String> disclaimed = disclaimedByNorm.getOrDefault(form, Set.of());
            Integer portfolio = maxPortfolioByNorm.get(form);
            List<FamousEntity> famous = famousByForm.getOrDefault(form, List.of());
            FamousEntity topFamous = famous.isEmpty() ? null : famous.getFirst();
            Integer draw = agg != null && agg.drawingCodes.size() == 1 ? agg.drawingCodes.iterator().next() : null;
            MarkRegister reg = agg != null && agg.registers.size() == 1 ? agg.registers.iterator().next() : null;
            if (st != null || agg != null || !disclaimed.isEmpty() || portfolio != null || topFamous != null) {
                result.put(form, new MarkBundleSignals(
                        st == null ? null : st.liveSerialCount(),
                        st == null ? null : st.distinctOwnerCount(),
                        st == null ? null : st.dictionaryWord(),
                        st == null ? null : st.wordZipf(),
                        disclaimed,
                        portfolio,
                        draw,
                        reg,
                        topFamous));
            }
        }
        return result;
    }

    private record TextStatsRow(
            Integer liveSerialCount,
            Integer distinctOwnerCount,
            Boolean dictionaryWord,
            Double wordZipf) {
    }

    private static final class SerialAgg {
        final Set<Integer> drawingCodes = new LinkedHashSet<>();
        final Set<MarkRegister> registers = new LinkedHashSet<>();
    }
}
