package com.thanhdatpb.listingguard.api.mark;

import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.plan.Pack;
import com.thanhdatpb.listingguard.api.plan.PlanService;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningRequest;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningResponse;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.sql.Array;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only mark intelligence: what the deployment knows about a mark (ADR-093 section 6). Never stores listing text;
 * every answer is a reference warning, not legal advice.
 */
@Service
public class MarkIntelligenceService {

    private final JdbcTemplate jdbc;
    private final TrademarkCatalogRuntime runtime;
    private final PlanService plans;
    private final PhraseScreeningService phraseScreening;

    public MarkIntelligenceService(JdbcTemplate jdbc, TrademarkCatalogRuntime runtime,
                                   PlanService plans, PhraseScreeningService phraseScreening) {
        this.jdbc = jdbc;
        this.runtime = runtime;
        this.plans = plans;
        this.phraseScreening = phraseScreening;
    }

    /** {@code GET /api/v1/marks/lookup}: everything known about one normalized mark text. */
    @Transactional(readOnly = true)
    public MarkLookupResult lookup(AuthenticatedClient client, String text, List<Integer> classes, int page, int size) {
        String normalized = normalize(text);
        Long bundleId = bundleId();
        boolean served = runtime.ready() && bundleId != null;

        MarkLookupResult.Distinctiveness distinctiveness = null;
        MarkLookupResult.FamousEntity famous = null;
        boolean disclaimer = false;
        List<MarkLookupResult.Serial> serials = List.of();
        int totalSerials = 0;
        String catalogVersion = null;
        String bundleVersion = null;
        List<MarkLookupResult.SourceLink> sourceLinks = new ArrayList<>();

        if (served) {
            catalogVersion = runtime.scanner().catalog().version();
            bundleVersion = bundleVersion();
            var stats = distinctiveness(bundleId, normalized);
            distinctiveness = stats.distinctiveness();
            disclaimer = stats.disclaimer();
            famous = stats.famousEntity();
            var paged = serials(bundleId, normalized, classes, page, size);
            serials = paged.serials();
            totalSerials = paged.total();
            var ruleset = runtime.scanner().ruleset();
            Set<MarkLookupResult.SourceLink> links = new LinkedHashSet<>();
            for (MarkLookupResult.Serial s : serials) {
                for (var l : ruleset.sourceLinks().resolve(List.of("uspto:" + s.serialNo()))) {
                    links.add(new MarkLookupResult.SourceLink(l.sourceId(), l.label(), l.url()));
                }
            }
            sourceLinks = new ArrayList<>(links);
            disclaimer = disclaimer(bundleId, serials.stream().map(MarkLookupResult.Serial::serialNo).toList());
        }

        return new MarkLookupResult(
                normalized, catalogVersion, bundleVersion, distinctiveness, disclaimer,
                famous == null ? null : new MarkLookupResult.FamousEntity(famous.wikidataId(), famous.label(), famous.kind()),
                new MarkLookupResult.EnforcementSummary(false),
                serials, totalSerials, page, size, sourceLinks);
    }

    /** {@code POST /api/v1/marks/screen}: up to N short phrases screened one by one (reuses phrase screening). */
    @Transactional(timeout = 30)
    public MarkScreenResult screen(AuthenticatedClient client, List<String> phrases) {
        int submitted = phrases.size();
        if (submitted > 25) {
            throw new MarkIntelligenceException(400, "too-many-phrases", "Send at most 25 phrases per request.");
        }
        var admission = plans.requirePack(client.id(), Pack.TRADEMARK_RISK);
        var request = new PhraseScreeningRequest(
                phrases.stream().map(t -> new PhraseScreeningRequest.PhraseInput(t, null)).toList(),
                "ETSY", null);
        var response = phraseScreening.screen(client, request);
        plans.charge(admission);
        List<MarkScreenResult.PhraseScreen> screens = new ArrayList<>();
        for (var row : response.phrases()) {
            List<MarkScreenResult.Candidate> candidates = new ArrayList<>();
            for (var f : row.findings()) {
                candidates.add(new MarkScreenResult.Candidate(f.mark(), null, f.risk(), List.of(), null));
            }
            screens.add(new MarkScreenResult.PhraseScreen(row.text(), candidates));
        }
        return new MarkScreenResult(screens, submitted);
    }

    /** {@code GET /api/v1/data-versions}: active catalog, bundle and scorer versions with dates and sources. */
    @Transactional(readOnly = true)
    public DataVersionsResult dataVersions() {
        String catalogVersion = null;
        if (runtime.ready()) {
            catalogVersion = runtime.scanner().catalog().version();
        }
        DataVersionsResult.Bundle bundle = null;
        Long bid = bundleId();
        if (bid != null) {
            String version = bundleVersion();
            @SuppressWarnings("unchecked")
            Map<String, Object> row = jdbc.queryForMap("""
                    SELECT created_at, manifest_sha256 FROM tm_data_bundle WHERE id = ?""", bid);
            Object createdAt = row.get("created_at");
            OffsetDateTime bundleDate = createdAt == null ? null
                    : createdAt instanceof OffsetDateTime o ? o
                    : createdAt instanceof Timestamp t ? t.toInstant().atOffset(ZoneOffset.UTC)
                    : OffsetDateTime.parse(String.valueOf(createdAt));
            bundle = new DataVersionsResult.Bundle(version, bundleDate, "tm_data_bundle manifest",
                    String.valueOf(row.get("manifest_sha256")));
        }
        DataVersionsResult.Scorer scorerResult = null;
        if (runtime.ready()) {
            var rs = runtime.scanner().ruleset().riskScorer();
            if (rs != null) {
                scorerResult = new DataVersionsResult.Scorer(rs.version());
            }
        }
        return new DataVersionsResult(
                new DataVersionsResult.Catalog(catalogVersion, null, "trademark_catalog_version"),
                bundle, scorerResult);
    }

    private String normalize(String text) {
        if (text == null) {
            return null;
        }
        if (runtime.ready()) {
            return new TextNormalizer(runtime.scanner().ruleset().normalization()).normalizeMark(text);
        }
        return text.trim().toLowerCase(Locale.ROOT);
    }

    private Long bundleId() {
        return jdbc.queryForObject("SELECT id FROM tm_data_bundle ORDER BY id DESC LIMIT 1", Long.class);
    }

    private String bundleVersion() {
        return jdbc.queryForObject("SELECT version FROM tm_data_bundle ORDER BY id DESC LIMIT 1", String.class);
    }

    private Stats distinctiveness(Long bundleId, String normalized) {
        return jdbc.query("""
                SELECT live_serial_count, distinct_owner_count, dictionary_word, word_zipf, char_length, word_count,
                       distinctiveness_tier, distinctiveness_reason, disclaimed_tokens
                FROM tm_text_stats WHERE bundle_id = ? AND normalized = ?""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, normalized);
                },
                (rs, rowNum) -> new Stats(
                        new MarkLookupResult.Distinctiveness(
                                rs.getObject("live_serial_count", Integer.class),
                                rs.getObject("distinct_owner_count", Integer.class),
                                rs.getBoolean("dictionary_word"),
                                rs.getObject("word_zipf", Double.class),
                                rs.getObject("char_length", Integer.class),
                                rs.getObject("word_count", Integer.class),
                                rs.getString("distinctiveness_tier"),
                                rs.getString("distinctiveness_reason")),
                        !rs.getString("disclaimed_tokens").isBlank(),
                        famous(bundleId, normalized)))
                .stream().findFirst()
                .orElse(new Stats(null, false, null));
    }

    private MarkLookupResult.FamousEntity famous(Long bundleId, String normalized) {
        return jdbc.query("""
                SELECT wikidata_id, label, kind FROM famous_entity
                WHERE bundle_id = ? AND (normalized_label = ? OR ? = ANY (normalized_aliases))""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, normalized);
                    ps.setString(3, normalized);
                },
                (rs, rowNum) -> new MarkLookupResult.FamousEntity(rs.getString("wikidata_id"),
                        rs.getString("label"), rs.getString("kind")))
                .stream().findFirst().orElse(null);
    }

    private Paged serials(Long bundleId, String normalized, List<Integer> classes, int page, int size) {
        String[] classArray = classes == null ? null : classes.stream().map(String::valueOf).toArray(String[]::new);
        Integer total = jdbc.query("""
                SELECT COUNT(*) FROM tm_serial_meta s
                WHERE s.bundle_id = ? AND s.normalized = ?
                  AND (? IS NULL OR EXISTS (
                        SELECT 1 FROM tm_goods g
                        WHERE g.bundle_id = s.bundle_id AND g.serial_no = s.serial_no AND g.nice_class = ANY (?)))
                """,
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, normalized);
                    if (classArray == null) {
                        ps.setNull(3, java.sql.Types.VARCHAR);
                    } else {
                        Array arr = ps.getConnection().createArrayOf("text", classArray);
                        ps.setArray(3, arr);
                    }
                }, (rs, rowNum) -> rs.getInt(1)).stream().findFirst().orElse(0);
        if (total == null || total == 0) {
            return new Paged(List.of(), 0);
        }
        int from = Math.min(page * size, total);
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT s.serial_no, s.drawing_code, s.register
                FROM tm_serial_meta s
                WHERE s.bundle_id = ? AND s.normalized = ?
                  AND (? IS NULL OR EXISTS (
                        SELECT 1 FROM tm_goods g
                        WHERE g.bundle_id = s.bundle_id AND g.serial_no = s.serial_no AND g.nice_class = ANY (?)))
                ORDER BY s.serial_no
                LIMIT ? OFFSET ?""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, normalized);
                    if (classArray == null) {
                        ps.setNull(3, java.sql.Types.VARCHAR);
                    } else {
                        Array arr = ps.getConnection().createArrayOf("text", classArray);
                        ps.setArray(3, arr);
                    }
                    ps.setInt(4, size);
                    ps.setInt(5, from);
                }, (rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("serial_no", rs.getString("serial_no"));
                    m.put("drawing_code", rs.getObject("drawing_code", Integer.class));
                    m.put("register", rs.getString("register"));
                    return m;
                });
        Map<String, MarkLookupResult.Serial> bySerial = new LinkedHashMap<>();
        for (var r : rows) {
            String serial = String.valueOf(r.get("serial_no"));
            bySerial.put(serial, new MarkLookupResult.Serial(serial, (Integer) r.get("drawing_code"),
                    (String) r.get("register"), List.of(), List.of()));
        }
        List<String> serialNos = new ArrayList<>(bySerial.keySet());
        Map<String, List<String>> owners = owners(bundleId, serialNos);
        Map<String, List<Integer>> classesBySerial = classesBySerial(bundleId, serialNos);
        List<MarkLookupResult.Serial> out = new ArrayList<>();
        for (String serial : serialNos) {
            MarkLookupResult.Serial s = bySerial.get(serial);
            out.add(new MarkLookupResult.Serial(s.serialNo(), s.drawingCode(), s.register(),
                    owners.getOrDefault(serial, List.of()),
                    classesBySerial.getOrDefault(serial, List.of())));
        }
        return new Paged(out, total);
    }

    private Map<String, List<String>> owners(Long bundleId, List<String> serials) {
        if (serials.isEmpty()) {
            return Map.of();
        }
        String[] arr = serials.toArray(String[]::new);
        Map<String, List<String>> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT serial_no, owner_id FROM tm_owner
                WHERE bundle_id = ? AND serial_no = ANY (?)""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", arr));
                },
                (rs, rowNum) -> out.computeIfAbsent(rs.getString("serial_no"), k -> new ArrayList<>())
                        .add(rs.getString("owner_id")));
        return out;
    }

    private Map<String, List<Integer>> classesBySerial(Long bundleId, List<String> serials) {
        if (serials.isEmpty()) {
            return Map.of();
        }
        String[] arr = serials.toArray(String[]::new);
        Map<String, List<Integer>> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT serial_no, nice_class FROM tm_goods
                WHERE bundle_id = ? AND serial_no = ANY (?)""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", arr));
                },
                (rs, rowNum) -> out.computeIfAbsent(rs.getString("serial_no"), k -> new ArrayList<>())
                        .add(rs.getInt("nice_class")));
        return out;
    }

    private boolean disclaimer(Long bundleId, List<String> serials) {
        if (serials.isEmpty()) {
            return false;
        }
        String[] arr = serials.toArray(String[]::new);
        return jdbc.query("""
                SELECT COUNT(*) > 0 AS has_disclaimer FROM tm_disclaimer
                WHERE bundle_id = ? AND serial_no = ANY (?)""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", arr));
                }, (rs, rowNum) -> rs.getBoolean("has_disclaimer"))
                .stream().findFirst().orElse(false);
    }

    private record Stats(MarkLookupResult.Distinctiveness distinctiveness, boolean disclaimer,
                         MarkLookupResult.FamousEntity famousEntity) {
    }

    private record Paged(List<MarkLookupResult.Serial> serials, int total) {
    }

    /** 4xx thrown by this service; the controller turns it into an RFC 7807 problem. */
    public static final class MarkIntelligenceException extends RuntimeException {
        private final int status;
        private final String code;
        private final String detail;

        MarkIntelligenceException(int status, String code, String detail) {
            super(detail);
            this.status = status;
            this.code = code;
            this.detail = detail;
        }
    }
}
