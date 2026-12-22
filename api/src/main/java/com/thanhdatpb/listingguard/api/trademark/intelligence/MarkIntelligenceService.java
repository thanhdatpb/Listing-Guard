package com.thanhdatpb.listingguard.api.trademark.intelligence;

import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.plan.Pack;
import com.thanhdatpb.listingguard.api.plan.PlanService;
import com.thanhdatpb.listingguard.api.trademark.PostgresFamousEntityLookup;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult.CatalogStatus;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult.DataVersionsView;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult.RiskReasonView;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult.SourceLinkView;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.BundleInfo;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.BundleSourceInfo;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.Candidate;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.CatalogInfo;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.DataVersionsResult;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.Distinctiveness;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.FamousEntityView;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.MarkLookupResult;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.MarkScreenRequest;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.MarkScreenResult;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.PhraseScreen;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.ScorerInfo;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.Serial;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.trademark.DataVersions;
import com.thanhdatpb.listingguard.trademark.PhraseScreening;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.sql.Array;
import java.sql.Date;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Read-only mark intelligence endpoints (ADR-093 section 5): mark lookup, short phrase screening, and data versions.
 * Requires API key auth, applies client-scoped plan/quota checks, and never stores or logs request text.
 */
@Service
@EnableConfigurationProperties(MarkIntelligenceProperties.class)
public class MarkIntelligenceService {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final TrademarkCatalogRuntime runtime;
    private final TrademarkRulesets rulesets;
    private final NormalizerRegistry normalizers;
    private final WatchlistService watchlists;
    private final PlanService plans;
    private final MarkIntelligenceProperties properties;

    public MarkIntelligenceService(JdbcTemplate jdbc,
                                   TransactionTemplate transactions,
                                   TrademarkCatalogRuntime runtime,
                                   TrademarkRulesets rulesets,
                                   NormalizerRegistry normalizers,
                                   WatchlistService watchlists,
                                   PlanService plans,
                                   MarkIntelligenceProperties properties) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.runtime = runtime;
        this.rulesets = rulesets;
        this.normalizers = normalizers;
        this.watchlists = watchlists;
        this.plans = plans;
        this.properties = properties;
    }

    /**
     * {@code GET /api/v1/marks/lookup}: returns distinctiveness stats, famous-entity matches, capped/paged live
     * serials, owners, Nice classes, disclaimer flag, and USPTO TSDR links for one normalized mark text.
     */
    public MarkLookupResult lookup(AuthenticatedClient client, String text, List<Integer> classes,
                                   int page, Integer requestedSize) {
        var admission = plans.requirePack(client.id(), Pack.TRADEMARK_RISK);
        if (text == null || text.isBlank()) {
            throw new MarkIntelligenceException(HttpStatus.BAD_REQUEST, "invalid-request", "text must not be blank.");
        }
        if (page < 0) {
            throw new MarkIntelligenceException(HttpStatus.BAD_REQUEST, "invalid-request", "page must be >= 0.");
        }
        int size = requestedSize == null ? properties.lookupDefaultPageSize() : requestedSize;
        if (size < 1 || size > properties.lookupMaxPageSize()) {
            throw new MarkIntelligenceException(HttpStatus.BAD_REQUEST, "invalid-request",
                    "size must be between 1 and " + properties.lookupMaxPageSize() + ".");
        }
        List<Integer> distinctClasses = validateClasses(classes);

        TrademarkCatalogRuntime.Serving serving = runtime.serving("ETSY");
        String normalized = new TextNormalizer(serving.scanner().ruleset().normalization()).normalizeMark(text);
        if (properties.quotaLookupUnits() > 0) {
            plans.requireQuota(admission);
        }

        Optional<TrademarkCatalogRuntime.BundleRef> bundleOpt = runtime.activeBundle();
        String catalogVersion = serving.catalogVersion();
        String bundleVersion = bundleOpt.map(TrademarkCatalogRuntime.BundleRef::version).orElse(null);
        DataVersionsView versionsView = toDataVersionsView(serving.scanner().dataVersions(), catalogVersion, bundleVersion);

        if (normalized.isEmpty() || bundleOpt.isEmpty()) {
            if (properties.quotaLookupUnits() > 0) {
                transactions.executeWithoutResult(status -> plans.charge(admission, properties.quotaLookupUnits()));
            }
            return new MarkLookupResult(normalized, catalogVersion, bundleVersion, null, false, List.of(),
                    List.of(), 0, false, page, size, List.of(), versionsView);
        }

        long bundleId = bundleOpt.get().id();
        return transactions.execute(status -> {
            if (properties.quotaLookupUnits() > 0) {
                plans.charge(admission, properties.quotaLookupUnits());
            }
            Distinctiveness distinctiveness = loadDistinctiveness(bundleId, normalized);
            List<FamousEntityView> famous = new PostgresFamousEntityLookup(jdbc, bundleId)
                    .findByNormalizedForms(Set.of(normalized))
                    .getOrDefault(normalized, List.of())
                    .stream()
                    .map(MarkIntelligenceService::toFamousView)
                    .toList();
            PagedSerials paged = loadSerials(bundleId, normalized, distinctClasses, page, size);
            List<String> serialNos = paged.serials().stream().map(Serial::serialNo).toList();
            boolean anyDisclaimer = paged.serials().stream().anyMatch(Serial::hasDisclaimer)
                    || (!serialNos.isEmpty() && hasAnyDisclaimer(bundleId, serialNos));
            List<SourceLinkView> sourceLinks = resolveSourceLinks(serving, serialNos);
            return new MarkLookupResult(normalized, catalogVersion, bundleVersion, distinctiveness, anyDisclaimer,
                    famous, paged.serials(), paged.total(), paged.capped(), page, size, sourceLinks, versionsView);
        });
    }

    /**
     * {@code POST /api/v1/marks/screen}: screens up to {@code screenMaxPhrases} short phrases against the served
     * catalog and active risk scorer. Reuses {@link PhraseScreening} and never stores or logs submitted text.
     */
    public MarkScreenResult screen(AuthenticatedClient client, MarkScreenRequest request) {
        var admission = plans.requirePack(client.id(), Pack.TRADEMARK_RISK);
        if (request == null || request.phrases() == null || request.phrases().isEmpty()) {
            throw new MarkIntelligenceException(HttpStatus.BAD_REQUEST, "invalid-request",
                    "phrases must contain at least one phrase.");
        }
        List<String> phrases = request.phrases();
        int maxPhrases = properties.screenMaxPhrases();
        if (phrases.size() > maxPhrases) {
            throw new MarkIntelligenceException(HttpStatus.BAD_REQUEST, "too-many-phrases",
                    "Send at most " + maxPhrases + " phrases per request.",
                    Map.of("maxPhrases", maxPhrases, "submitted", phrases.size()));
        }
        for (String phrase : phrases) {
            if (phrase == null) {
                throw new MarkIntelligenceException(HttpStatus.BAD_REQUEST, "invalid-request",
                        "phrases entries must not be null.");
            }
        }

        String rawMarketplace = request.marketplace() == null || request.marketplace().isBlank()
                ? "ETSY" : request.marketplace();
        String marketplace = normalizers.get(rawMarketplace).marketplace().toUpperCase(Locale.ROOT);
        String productType = validateProductType(request.productType());

        var activeWatchlist = watchlists == null ? WatchlistService.Active.NONE : watchlists.active(client.id());
        var watchlist = activeWatchlist.watchlist();
        var components = new TreeMap<>(watchlist.fingerprintComponents());
        components.put("watchlist-revision", Long.toString(activeWatchlist.revision()));
        components.put("phrase-screening", PhraseScreening.VERSION + "/fuzzy-" + properties.screenMaxFuzzyPhrases());

        var demo = runtime.demoServing(client.id(), marketplace, components);
        var serving = demo.orElseGet(() -> !runtime.ready() && (!watchlist.isEmpty() || runtime.namesWithoutCatalog()) ? null : runtime.serving(marketplace, components));
        var unserved = serving == null ? runtime.withoutCatalog(marketplace, components) : null;
        TrademarkScanner scanner = serving == null ? unserved.scanner() : serving.scanner();

        if (properties.quotaScreenUnits() > 0) {
            plans.requireQuota(admission);
        }

        List<PhraseScreening.Input> inputs = phrases.stream()
                .map(p -> new PhraseScreening.Input(p, null))
                .toList();
        var batch = PhraseScreening.screen(scanner, inputs, productType, watchlist, properties.screenMaxFuzzyPhrases());

        if (properties.quotaScreenUnits() > 0) {
            transactions.executeWithoutResult(status -> plans.charge(admission, properties.quotaScreenUnits()));
        }

        List<PhraseScreen> outPhrases = batch.phrases().stream()
                .map(row -> new PhraseScreen(
                        row.text(),
                        row.verdict(),
                        row.completeness(),
                        row.fuzzySkipped(),
                        row.findings().stream().map(f -> new Candidate(
                                f.ruleId(),
                                f.risk(),
                                f.mark(),
                                f.matchType(),
                                f.sourceIds(),
                                f.sourceLinks().stream()
                                        .map(l -> new SourceLinkView(l.sourceId(), l.label(), l.url()))
                                        .toList(),
                                f.riskScore(),
                                f.proposedRiskLevel(),
                                f.reasons() == null ? null : f.reasons().stream().map(RiskReasonView::of).toList(),
                                f.floorReason())).toList()))
                .toList();

        return new MarkScreenResult(
                marketplace,
                batch.rulesetVersion(),
                batch.catalogVersion(),
                CatalogStatus.valueOf(batch.catalogStatus().name()),
                batch.completeness(),
                batch.disclaimer(),
                toDataVersionsView(scanner.dataVersions(), batch.catalogVersion(), null),
                outPhrases,
                outPhrases.size());
    }

    /** {@code GET /api/v1/data-versions}: active catalog, bundle and scorer versions with dates and sources. */
    @Transactional(readOnly = true)
    public DataVersionsResult dataVersions() {
        CatalogInfo catalog = runtime.activeCatalogVersionId().flatMap(this::loadCatalogInfo).orElse(null);
        BundleInfo bundle = runtime.activeBundle().flatMap(b -> loadBundleInfo(b.id())).orElse(null);
        ScorerInfo scorer = new ScorerInfo(
                runtime.scorerEnabled(),
                runtime.configuredScorerVersion(),
                runtime.activeRulesetVersion());
        return new DataVersionsResult(catalog, bundle, scorer);
    }

    private Optional<CatalogInfo> loadCatalogInfo(long catalogVersionId) {
        List<CatalogInfo> rows = jdbc.query("""
                SELECT version, source_name, source_reference, source_license, source_date, imported_at
                FROM trademark_catalog_version
                WHERE id = ?""",
                (rs, rowNum) -> {
                    Date sourceDate = rs.getDate("source_date");
                    Timestamp importedAt = rs.getTimestamp("imported_at");
                    return new CatalogInfo(
                            rs.getString("version"),
                            rs.getString("source_name"),
                            rs.getString("source_reference"),
                            rs.getString("source_license"),
                            sourceDate == null ? null : sourceDate.toLocalDate(),
                            importedAt == null ? null : importedAt.toInstant());
                },
                catalogVersionId);
        return rows.stream().findFirst();
    }

    private Optional<BundleInfo> loadBundleInfo(long bundleId) {
        List<BundleSourceInfo> sources = jdbc.query("""
                SELECT source_key, name, url, revision, license, retrieved_at, sha256
                FROM tm_data_bundle_source
                WHERE bundle_id = ?
                ORDER BY source_key""",
                (rs, rowNum) -> {
                    Date retrievedAt = rs.getDate("retrieved_at");
                    return new BundleSourceInfo(
                            rs.getString("source_key"),
                            rs.getString("name"),
                            rs.getString("url"),
                            rs.getString("revision"),
                            rs.getString("license"),
                            retrievedAt == null ? null : retrievedAt.toLocalDate(),
                            rs.getString("sha256").trim());
                },
                bundleId);
        List<BundleInfo> rows = jdbc.query("""
                SELECT version, catalog_version, created_at, imported_at, manifest_sha256
                FROM tm_data_bundle
                WHERE id = ?""",
                (rs, rowNum) -> {
                    Timestamp createdAt = rs.getTimestamp("created_at");
                    Timestamp importedAt = rs.getTimestamp("imported_at");
                    return new BundleInfo(
                            rs.getString("version"),
                            rs.getString("catalog_version"),
                            createdAt == null ? null : createdAt.toInstant(),
                            importedAt == null ? null : importedAt.toInstant(),
                            rs.getString("manifest_sha256").trim(),
                            sources);
                },
                bundleId);
        return rows.stream().findFirst();
    }

    private Distinctiveness loadDistinctiveness(long bundleId, String normalized) {
        return jdbc.query("""
                SELECT live_serial_count, distinct_owner_count, nice_class_count, dictionary_word, word_zipf,
                       char_length, word_count, distinctiveness_tier, distinctiveness_reason
                FROM tm_text_stats
                WHERE bundle_id = ? AND normalized = ?""",
                (rs, rowNum) -> new Distinctiveness(
                        rs.getObject("live_serial_count", Integer.class),
                        rs.getObject("distinct_owner_count", Integer.class),
                        rs.getObject("nice_class_count", Integer.class),
                        rs.getObject("dictionary_word", Boolean.class),
                        rs.getObject("word_zipf", Double.class),
                        rs.getObject("char_length", Integer.class),
                        rs.getObject("word_count", Integer.class),
                        rs.getString("distinctiveness_tier"),
                        rs.getString("distinctiveness_reason")),
                bundleId, normalized)
                .stream().findFirst().orElse(null);
    }

    private PagedSerials loadSerials(long bundleId, String normalized, List<Integer> classes, int page, int size) {
        Short[] classShorts = classes.isEmpty() ? null
                : classes.stream().map(Integer::shortValue).toArray(Short[]::new);

        String countSql = classShorts == null
                ? "SELECT COUNT(*) FROM tm_serial_meta s WHERE s.bundle_id = ? AND s.normalized = ?"
                : """
                  SELECT COUNT(*) FROM tm_serial_meta s
                  WHERE s.bundle_id = ? AND s.normalized = ?
                    AND EXISTS (
                        SELECT 1 FROM tm_goods g
                        WHERE g.bundle_id = s.bundle_id AND g.serial_no = s.serial_no AND g.nice_class = ANY (?))
                  """;

        int total = jdbc.query(countSql, ps -> {
            ps.setLong(1, bundleId);
            ps.setString(2, normalized);
            if (classShorts != null) {
                Array arr = ps.getConnection().createArrayOf("smallint", classShorts);
                ps.setArray(3, arr);
            }
        }, (rs, rowNum) -> rs.getInt(1)).stream().findFirst().orElse(0);

        if (total == 0) {
            return new PagedSerials(List.of(), 0, false);
        }

        int maxSerials = properties.lookupMaxSerials();
        boolean capped = total > maxSerials;
        int effectiveTotal = Math.min(total, maxSerials);
        int offset = page * size;
        if (offset >= effectiveTotal) {
            return new PagedSerials(List.of(), total, capped);
        }
        int fetchLimit = Math.min(size, effectiveTotal - offset);

        String pageSql = classShorts == null
                ? """
                  SELECT s.serial_no, s.drawing_code, s.register, s.opposition_count, s.cancellation_count
                  FROM tm_serial_meta s
                  WHERE s.bundle_id = ? AND s.normalized = ?
                  ORDER BY s.serial_no
                  LIMIT ? OFFSET ?"""
                : """
                  SELECT s.serial_no, s.drawing_code, s.register, s.opposition_count, s.cancellation_count
                  FROM tm_serial_meta s
                  WHERE s.bundle_id = ? AND s.normalized = ?
                    AND EXISTS (
                        SELECT 1 FROM tm_goods g
                        WHERE g.bundle_id = s.bundle_id AND g.serial_no = s.serial_no AND g.nice_class = ANY (?))
                  ORDER BY s.serial_no
                  LIMIT ? OFFSET ?""";

        List<SerialHeader> headers = jdbc.query(pageSql, ps -> {
            int idx = 1;
            ps.setLong(idx++, bundleId);
            ps.setString(idx++, normalized);
            if (classShorts != null) {
                Array arr = ps.getConnection().createArrayOf("smallint", classShorts);
                ps.setArray(idx++, arr);
            }
            ps.setInt(idx++, fetchLimit);
            ps.setInt(idx, offset);
        }, (rs, rowNum) -> new SerialHeader(
                rs.getString("serial_no"),
                rs.getObject("drawing_code", Integer.class),
                rs.getString("register"),
                rs.getInt("opposition_count"),
                rs.getInt("cancellation_count")));

        List<String> serialNos = headers.stream().map(SerialHeader::serialNo).toList();
        Map<String, List<String>> ownersBySerial = loadOwners(bundleId, serialNos);
        Map<String, List<Integer>> classesBySerial = loadClassesBySerial(bundleId, serialNos);
        Set<String> disclaimedSerials = loadDisclaimedSerials(bundleId, serialNos);

        List<Serial> serials = headers.stream()
                .map(h -> new Serial(
                        h.serialNo(),
                        h.drawingCode(),
                        h.register(),
                        ownersBySerial.getOrDefault(h.serialNo(), List.of()),
                        classesBySerial.getOrDefault(h.serialNo(), List.of()),
                        disclaimedSerials.contains(h.serialNo()),
                        h.oppositionCount(),
                        h.cancellationCount()))
                .toList();

        return new PagedSerials(serials, total, capped);
    }

    private Map<String, List<String>> loadOwners(long bundleId, List<String> serials) {
        if (serials.isEmpty()) {
            return Map.of();
        }
        String[] arr = serials.toArray(String[]::new);
        Map<String, List<String>> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT serial_no, owner_id
                FROM tm_owner
                WHERE bundle_id = ? AND serial_no = ANY (?)
                ORDER BY serial_no, owner_id""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", arr));
                },
                rs -> {
                    out.computeIfAbsent(rs.getString("serial_no"), k -> new ArrayList<>())
                            .add(rs.getString("owner_id"));
                });
        return out;
    }

    private Map<String, List<Integer>> loadClassesBySerial(long bundleId, List<String> serials) {
        if (serials.isEmpty()) {
            return Map.of();
        }
        String[] arr = serials.toArray(String[]::new);
        Map<String, Set<Integer>> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT serial_no, nice_class
                FROM tm_goods
                WHERE bundle_id = ? AND serial_no = ANY (?)
                ORDER BY serial_no, nice_class""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", arr));
                },
                rs -> {
                    out.computeIfAbsent(rs.getString("serial_no"), k -> new LinkedHashSet<>())
                            .add(rs.getInt("nice_class"));
                });
        Map<String, List<Integer>> result = new LinkedHashMap<>();
        out.forEach((k, v) -> result.put(k, List.copyOf(v)));
        return result;
    }

    private Set<String> loadDisclaimedSerials(long bundleId, List<String> serials) {
        if (serials.isEmpty()) {
            return Set.of();
        }
        String[] arr = serials.toArray(String[]::new);
        Set<String> out = new LinkedHashSet<>();
        jdbc.query("""
                SELECT DISTINCT serial_no
                FROM tm_disclaimer
                WHERE bundle_id = ? AND serial_no = ANY (?)""",
                ps -> {
                    ps.setLong(1, bundleId);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", arr));
                },
                rs -> {
                    out.add(rs.getString("serial_no"));
                });
        return out;
    }

    private boolean hasAnyDisclaimer(long bundleId, List<String> serials) {
        return !loadDisclaimedSerials(bundleId, serials).isEmpty();
    }

    private List<SourceLinkView> resolveSourceLinks(TrademarkCatalogRuntime.Serving serving, List<String> serialNos) {
        if (serialNos.isEmpty()) {
            return List.of();
        }
        var links = serving.scanner().ruleset().sourceLinks();
        List<String> sourceIds = serialNos.stream().map(s -> "uspto:" + s).toList();
        return links.resolve(sourceIds).stream()
                .map(l -> new SourceLinkView(l.sourceId(), l.label(), l.url()))
                .toList();
    }

    private String validateProductType(String requested) {
        if (requested == null || requested.isBlank()) {
            return null;
        }
        String trimmed = requested.strip();
        rulesets.ruleset().productClasses().classesOf(trimmed);
        return trimmed;
    }

    private static List<Integer> validateClasses(List<Integer> classes) {
        if (classes == null || classes.isEmpty()) {
            return List.of();
        }
        Set<Integer> distinct = new LinkedHashSet<>();
        for (Integer c : classes) {
            if (c == null || c < 1 || c > 45) {
                throw new MarkIntelligenceException(HttpStatus.BAD_REQUEST, "invalid-request",
                        "Nice classes must be between 1 and 45.");
            }
            distinct.add(c);
        }
        return List.copyOf(distinct);
    }

    private static FamousEntityView toFamousView(FamousEntity entity) {
        return new FamousEntityView(entity.wikidataId(), entity.label(), entity.kind().name(), entity.aliases());
    }

    private DataVersionsView toDataVersionsView(DataVersions scannerVersions, String catalogVersion, String bundleVersion) {
        if (scannerVersions != null) {
            return DataVersionsView.of(scannerVersions);
        }
        if (catalogVersion == null && bundleVersion == null) {
            return null;
        }
        return new DataVersionsView(catalogVersion, bundleVersion,
                runtime.scorerEnabled() ? runtime.configuredScorerVersion() : null);
    }

    private record SerialHeader(String serialNo, Integer drawingCode, String register,
                                int oppositionCount, int cancellationCount) {
    }

    private record PagedSerials(List<Serial> serials, int total, boolean capped) {
    }
}
