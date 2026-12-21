package com.thanhdatpb.listingguard.trademark.evalreal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.TrademarkCheckInput;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntitySnapshot;
import com.thanhdatpb.listingguard.trademark.catalog.KnownEnforcerLookup;
import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import com.thanhdatpb.listingguard.trademark.catalog.SongLyricLookup;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.index.FuzzyTrademarkIndex;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.scoring.FuzzyIndexMatcher;
import com.thanhdatpb.listingguard.trademark.scoring.GoodsRelatedness;
import com.thanhdatpb.listingguard.trademark.scoring.Step5Finding;
import com.thanhdatpb.listingguard.trademark.scoring.Step5Scorer;
import com.thanhdatpb.listingguard.trademark.scoring.Step5bExtension;
import com.thanhdatpb.listingguard.trademark.scoring.TrademarkRecord;
import com.thanhdatpb.listingguard.trademark.scoring.UsptoStatusCodes;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Runs the three golden sets and the must-catch list through the old scanner and the Step 5 scorer
 * against a real trademark catalog in PostgreSQL, and writes aggregate tables only.
 *
 * <p>Nothing read from the catalog rows reaches the report: no mark, serial or owner. The connection
 * is read-only and the tool refuses a role that can write to the catalog. How to run it:
 * {@code docs/matching/eval-real.md}.
 */
public final class RealCatalogEval {

    static final String DEFAULT_RULESET = "rulesets/trademark-risk-2026-11b.yaml";

    private static final String NOW = "Cần sửa ngay";
    private static final String WATCH = "Nên xem";
    private static final String OK = "Ổn";
    private static final String UNDETERMINED = "UNKNOWN";
    private static final int DEFAULT_MAX_ENTRIES = 4_000_000;
    private static final int STATEMENT_TIMEOUT_MS = 900_000;
    private static final List<String> GOLDEN_SETS = List.of("amazon-us-pod-400.v4.jsonl",
            "amazon-us-pod-300-precision.v4.jsonl", "amazon-us-pod-hard-150.v1.1.jsonl");
    private static final String MUST_CATCH = "must-catch.jsonl";
    private static final ObjectMapper JSON = new ObjectMapper();

    private RealCatalogEval() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("usage: RealCatalogEval <report.md>   (database: LG_EVAL_DB_URL, LG_EVAL_DB_USER, "
                    + "LG_EVAL_DB_PASSWORD; required LG_EVAL_CATALOG_VERSION; optional LG_EVAL_MAX_ENTRIES, "
                    + "LG_EVAL_RULESET)");
            System.exit(2);
        }
        run(System.getenv(), Path.of(args[0]));
    }

    static void run(Map<String, String> env, Path report) throws Exception {
        String url = required(env, "LG_EVAL_DB_URL");
        TrademarkRuleset ruleset = TrademarkRulesetLoader.loadClasspath(
                env.getOrDefault("LG_EVAL_RULESET", DEFAULT_RULESET).replaceFirst("^classpath:", ""));
        TextNormalizer normalizer = new TextNormalizer(ruleset.normalization());
        try (Connection connection = DriverManager.getConnection(url, required(env, "LG_EVAL_DB_USER"),
                required(env, "LG_EVAL_DB_PASSWORD"))) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            refuseWritableRole(connection);
            setStatementTimeout(connection);
            CatalogVersion version = catalogVersion(connection, required(env, "LG_EVAL_CATALOG_VERSION"));
            int maxEntries = maxEntries(env.get("LG_EVAL_MAX_ENTRIES"));
            long expectedEntries = countEntries(connection, version.id());
            if (expectedEntries > maxEntries) {
                throw new IllegalStateException("catalog version has " + expectedEntries + " entries, above "
                        + "LG_EVAL_MAX_ENTRIES=" + maxEntries + "; increase the explicit bound only after "
                        + "checking available memory");
            }

            progress("reading the catalog");
            List<TrademarkRecord> records = new ArrayList<>();
            CatalogSnapshot snapshot = readIndex(connection, version.id(), normalizer, records);
            if (records.isEmpty()) {
                throw new IllegalStateException("the catalog version has no entries");
            }
            progress("indexed " + records.size() + " entries");

            FamousEntitySnapshot famous = FamousEntitySnapshot.loadClasspath(
                    FamousEntitySnapshot.DEFAULT_RESOURCE, normalizer);
            Step5Scorer newScorer = new Step5Scorer(new FuzzyIndexMatcher(snapshot.index(), records, normalizer),
                    new GoodsRelatedness(), new UsptoStatusCodes(),
                    List.of(new Step5bExtension(normalizer, records, Step5bExtension.AS_OF,
                            KnownEnforcerLookup.EMPTY, famous, SongLyricLookup.EMPTY)),
                    famous);
            TrademarkScanner oldScanner = new TrademarkScanner(ruleset,
                    new ReadOnlyJdbcCatalog(connection, version.id(), version.name()));

            Map<String, Counts> byCase = new TreeMap<>();
            Map<String, Counts> byProductType = new TreeMap<>();
            Counts total = new Counts();
            Map<HybridPolicy.Mode, Counts> trialTotals = new LinkedHashMap<>();
            for (HybridPolicy.Mode mode : HybridPolicy.Mode.values()) trialTotals.put(mode, new Counts());
            List<Map<String, String>> changedDecisions = new ArrayList<>();
            for (String set : GOLDEN_SETS) {
                List<JsonNode> listings = readJsonl(set);
                int done = 0;
                for (JsonNode listing : listings) {
                    String expected = listing.path("expected_level").asText();
                    String oldLevel = oldLevel(oldScanner, listing);
                    String newLevel = newLevel(newScorer, listing);
                    String productType = productType(listing);
                    byCase.computeIfAbsent(caseType(listing), ignored -> new Counts()).golden(expected, oldLevel, newLevel);
                    byProductType.computeIfAbsent(productType, ignored -> new Counts()).golden(expected, oldLevel, newLevel);
                    total.golden(expected, oldLevel, newLevel);
                    boolean strictEligible = NOW.equals(oldLevel) && OK.equals(newLevel)
                            && strictLegacyCategory(oldScanner, listing, famous, normalizer);
                    for (HybridPolicy.Mode mode : HybridPolicy.Mode.values()) {
                        HybridPolicy.Decision decision = HybridPolicy.decide(mode, oldLevel, newLevel, strictEligible);
                        trialTotals.get(mode).golden(expected, oldLevel, decision.level());
                        if (decision.reasonCode() != null) {
                            changedDecisions.add(Map.of("id", listing.path("id").asText(), "mode", mode.name(),
                                    "oldLevel", oldLevel, "step5Level", newLevel,
                                    "level", decision.level(), "reasonCode", decision.reasonCode()));
                        }
                    }
                    if (++done % 50 == 0 || done == listings.size()) {
                        progress(set + ": " + done + "/" + listings.size());
                    }
                }
            }
            for (JsonNode listing : readJsonl(MUST_CATCH)) {
                String expected = listing.path("expected_level").asText();
                String old = oldLevel(oldScanner, listing);
                String step5 = newLevel(newScorer, listing);
                boolean oldPass = expected.equals(old);
                boolean newPass = expected.equals(step5);
                byCase.computeIfAbsent(caseType(listing), ignored -> new Counts()).mustCatch(oldPass, newPass);
                byProductType.computeIfAbsent(productType(listing), ignored -> new Counts()).mustCatch(oldPass, newPass);
                total.mustCatch(oldPass, newPass);
                boolean strictEligible = NOW.equals(old) && OK.equals(step5)
                        && strictLegacyCategory(oldScanner, listing, famous, normalizer);
                for (HybridPolicy.Mode mode : HybridPolicy.Mode.values()) {
                    HybridPolicy.Decision decision = HybridPolicy.decide(mode, old, step5, strictEligible);
                    trialTotals.get(mode).mustCatch(oldPass, expected.equals(decision.level()));
                }
            }
            progress(MUST_CATCH + ": done");
            connection.rollback();

            if (snapshot.entries() != expectedEntries) {
                throw new IllegalStateException("catalog row count changed inside the evaluation snapshot");
            }
            Files.writeString(report, markdown(version, records.size(), snapshot.sha256(), maxEntries, famous,
                    ruleset, byCase, byProductType, total, trialTotals, changedDecisions), StandardCharsets.UTF_8);
            progress("wrote " + report);
        }
    }

    private static void setStatementTimeout(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('statement_timeout', ?, true)")) {
            statement.setString(1, Integer.toString(STATEMENT_TIMEOUT_MS));
            statement.execute();
        }
    }

    private static void refuseWritableRole(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT has_table_privilege(current_user, 'trademark_entry', "
                     + "'INSERT, UPDATE, DELETE, TRUNCATE')")) {
            rs.next();
            if (rs.getBoolean(1)) {
                throw new IllegalStateException("the database user can write to trademark_entry; connect as a "
                        + "read-only user (docs/matching/eval-real.md)");
            }
        }
    }

    record CatalogVersion(long id, String name) {
    }

    private static CatalogVersion catalogVersion(Connection connection, String requested) throws SQLException {
        String version = requested.strip();
        if (version.isEmpty()) {
            throw new IllegalArgumentException("LG_EVAL_CATALOG_VERSION must name an exact catalog version");
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id, version FROM trademark_catalog_version WHERE version = ?")) {
            statement.setString(1, version);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("the catalog version in LG_EVAL_CATALOG_VERSION does not exist");
                }
                CatalogVersion selectedVersion = new CatalogVersion(rs.getLong(1), rs.getString(2));
                if (rs.next()) {
                    throw new IllegalStateException("the catalog version in LG_EVAL_CATALOG_VERSION is not unique");
                }
                return selectedVersion;
            }
        }
    }

    private static int maxEntries(String configured) {
        if (configured == null || configured.isBlank()) {
            return DEFAULT_MAX_ENTRIES;
        }
        try {
            int value = Integer.parseInt(configured.strip());
            if (value < 1) {
                throw new NumberFormatException();
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("LG_EVAL_MAX_ENTRIES must be a positive integer", e);
        }
    }

    private static long countEntries(Connection connection, long versionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT count(*) FROM trademark_entry WHERE catalog_version_id = ?")) {
            statement.setLong(1, versionId);
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static CatalogSnapshot readIndex(Connection connection, long versionId, TextNormalizer normalizer,
                                             List<TrademarkRecord> records) throws SQLException {
        MessageDigest digest = sha256();
        long entries = 0;
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT normalized, display, nice_classes, status, common_word, source_ids, distinctiveness::text "
                        + "AS distinctiveness, drawing_code, register FROM trademark_entry "
                        + "WHERE catalog_version_id = ? ORDER BY id")) {
            statement.setLong(1, versionId);
            statement.setFetchSize(10_000);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    entries++;
                    updateDigest(digest, rs.getString("normalized"));
                    String display = rs.getString("display");
                    updateDigest(digest, display);
                    Array niceClasses = rs.getArray("nice_classes");
                    updateDigest(digest, arrayText(niceClasses));
                    updateDigest(digest, rs.getString("status"));
                    updateDigest(digest, Boolean.toString(rs.getBoolean("common_word")));
                    updateDigest(digest, arrayText(rs.getArray("source_ids")));
                    updateDigest(digest, rs.getString("distinctiveness"));
                    Integer drawingCode = rs.getObject("drawing_code", Integer.class);
                    updateDigest(digest, drawingCode == null ? null : drawingCode.toString());
                    updateDigest(digest, rs.getString("register"));
                    List<String> tokens = display == null || display.isBlank() ? List.of() : normalizer.tokenTexts(display);
                    if (tokens.isEmpty()) {
                        continue;
                    }
                    int recordId = records.size() + 1;
                    builder.addMark(recordId, tokens);
                    String status = rs.getString("status");
                    boolean dead = "EXPIRED".equals(status) || "CANCELLED".equals(status);
                    String register = rs.getString("register");
                    records.add(new TrademarkRecord(recordId, display, "", "", classes(niceClasses), "",
                            dead ? "DEAD" : "LIVE", null, false, null, rs.getObject("drawing_code", Integer.class), null,
                            register == null ? null : MarkRegister.valueOf(register)));
                }
            }
        }
        return new CatalogSnapshot(builder.build(versionId), entries, HexFormat.of().formatHex(digest.digest()));
    }

    private static String arrayText(Array array) throws SQLException {
        if (array == null) {
            return null;
        }
        Object[] values = (Object[]) array.getArray();
        List<String> parts = new ArrayList<>(values.length);
        for (Object value : values) {
            parts.add(value == null ? null : value.toString());
        }
        return String.join("\u0000", parts);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static void updateDigest(MessageDigest digest, String value) {
        byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
        digest.update((byte) (value == null ? 0 : 1));
        digest.update((byte) (bytes.length >>> 24));
        digest.update((byte) (bytes.length >>> 16));
        digest.update((byte) (bytes.length >>> 8));
        digest.update((byte) bytes.length);
        digest.update(bytes);
    }

    private record CatalogSnapshot(FuzzyTrademarkIndex index, long entries, String sha256) {
    }

    static List<Integer> classes(Array array) throws SQLException {
        List<Integer> classes = new ArrayList<>();
        for (Object value : (Object[]) array.getArray()) {
            classes.add(((Number) value).intValue());
        }
        return classes;
    }

    private static List<JsonNode> readJsonl(String file) throws IOException {
        try (InputStream in = RealCatalogEval.class.getResourceAsStream("/matching/" + file)) {
            if (in == null) {
                throw new IllegalStateException("missing evaluation set on the classpath: " + file);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.isBlank())
                    .map(line -> {
                        try {
                            return JSON.readTree(line);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    })
                    .toList();
        }
    }

    private static String caseType(JsonNode listing) {
        String caseType = listing.path("case_type").asText("");
        return caseType.isBlank() ? "(blank)" : caseType;
    }

    private static List<String> bullets(JsonNode listing) {
        List<String> bullets = new ArrayList<>();
        listing.path("bullets").forEach(bullet -> bullets.add(bullet.asText()));
        return bullets;
    }

    /**
     * The old catalog result has no category field. For the real run, use only a HIGH
     * old finding's matched mark and the packaged entity kind (or its sports rule).
     * An uncategorized hit cannot trigger H3.
     */
    private static boolean strictLegacyCategory(TrademarkScanner scanner, JsonNode listing,
                                                FamousEntitySnapshot famous, TextNormalizer normalizer) {
        TrademarkResult result = scanner.scan(new TrademarkCheckInput(listing.path("title").asText(), List.of(),
                bullets(listing), listing.path("description").asText(""), listing.path("brand").asText(""), null,
                listing.path("search_terms").asText(""), null));
        return result.findings().stream().anyMatch(finding -> {
            if (finding.risk() != RiskLevel.HIGH) return false;
            if (RuleIds.GEO_SPORT_COMBINATION.equals(finding.ruleId())) return true;
            if (finding.evidence() == null || finding.evidence().matchedMark() == null) return false;
            String mark = normalizer.normalizeMark(finding.evidence().matchedMark());
            return famous.findByNormalizedForms(Set.of(mark)).getOrDefault(mark, List.of()).stream()
                    .anyMatch(entity -> entity.kind() == FamousEntity.Kind.BRAND
                            || entity.kind() == FamousEntity.Kind.CHARACTER
                            || entity.kind() == FamousEntity.Kind.FRANCHISE
                            || entity.kind() == FamousEntity.Kind.SPORTS_TEAM);
        });
    }

    private static String oldLevel(TrademarkScanner scanner, JsonNode listing) {
        TrademarkResult result = scanner.scan(new TrademarkCheckInput(listing.path("title").asText(), List.of(),
                bullets(listing), listing.path("description").asText(""), listing.path("brand").asText(""), null,
                listing.path("search_terms").asText(""), null));
        return switch (result.riskLevel()) {
            case HIGH -> NOW;
            case MEDIUM -> WATCH;
            case LOW -> OK;
            case UNKNOWN -> UNDETERMINED;
        };
    }

    /** The same fields and product-type guess as GoldenHarnessTest. */
    private static String newLevel(Step5Scorer scorer, JsonNode listing) {
        String title = listing.path("title").asText();
        String description = listing.path("description").asText("");
        String searchTerms = listing.path("search_terms").asText("");
        List<String> bullets = bullets(listing);
        String productType = productType(Stream.concat(Stream.of(title, description, searchTerms), bullets.stream())
                .collect(Collectors.joining(" ")).toLowerCase(Locale.ROOT));
        List<String> fields = new ArrayList<>();
        fields.add(title);
        fields.addAll(bullets);
        fields.addAll(List.of(description, searchTerms, listing.path("brand").asText(""),
                listing.path("image_text").asText("")));
        List<Step5Finding> findings = new ArrayList<>();
        fields.forEach(field -> findings.addAll(scorer.score(field, productType)));
        return scorer.overallLevel(findings).vietnamese();
    }

    private static String productType(JsonNode listing) {
        String title = listing.path("title").asText();
        String description = listing.path("description").asText("");
        String searchTerms = listing.path("search_terms").asText("");
        List<String> bullets = bullets(listing);
        String inferred = productType(Stream.concat(Stream.of(title, description, searchTerms), bullets.stream())
                .collect(Collectors.joining(" ")).toLowerCase(Locale.ROOT));
        return inferred == null ? "(unknown)" : inferred;
    }

    private static String productType(String text) {
        if (text.matches(".*\\b(phone case|cell phone case|phonecase)\\b.*")) return "phone case";
        if (text.matches(".*\\bhoodie(s)?\\b.*")) return "hoodie";
        if (text.matches(".*\\b(t-?shirts?|tees?)\\b.*")) return "tshirt";
        if (text.matches(".*\\b(coffee )?mugs?\\b.*")) return "mug";
        if (text.matches(".*\\btumblers?\\b.*")) return "tumbler";
        if (text.matches(".*\\bposters?\\b.*")) return "poster";
        if (text.matches(".*\\bstickers?\\b.*")) return "sticker";
        if (text.matches(".*\\btote bags?\\b.*")) return "tote bag";
        return null;
    }

    private static final class Counts {
        int mustCatch;
        int oldMust;
        int newMust;
        int oldPassNewFail;
        int mustOldPassNewFail;
        int oldWrongNewCorrect;
        int highRiskToAcceptable;
        final int[][] oldConfusion = new int[3][4];
        final int[][] newConfusion = new int[3][4];

        void golden(String expected, String oldLevel, String newLevel) {
            List<String> levels = List.of(NOW, WATCH, OK, UNDETERMINED);
            int expectedIndex = levels.indexOf(expected);
            if (expectedIndex < 0) {
                throw new IllegalArgumentException("Unknown expected level: " + expected);
            }
            oldConfusion[expectedIndex][levelIndex(levels, oldLevel)]++;
            newConfusion[expectedIndex][levelIndex(levels, newLevel)]++;
            if (!expected.equals(oldLevel) && expected.equals(newLevel)) oldWrongNewCorrect++;
            if (NOW.equals(expected) && OK.equals(newLevel)) highRiskToAcceptable++;
            if (expected.equals(oldLevel) && !expected.equals(newLevel)) {
                oldPassNewFail++;
            }
        }

        void mustCatch(boolean oldPass, boolean newPass) {
            mustCatch++;
            oldMust += oldPass ? 1 : 0;
            newMust += newPass ? 1 : 0;
            mustOldPassNewFail += oldPass && !newPass ? 1 : 0;
        }

        Map<String, Object> aggregate() {
            Map<String, Object> value = new TreeMap<>();
            value.put("old", engine(oldConfusion, oldMust));
            value.put("candidate", engine(newConfusion, newMust));
            value.put("oldCorrectNewWrong", oldPassNewFail);
            value.put("oldWrongNewCorrect", oldWrongNewCorrect);
            value.put("highRiskToAcceptable", highRiskToAcceptable);
            value.put("mustCatchOldCorrectNewWrong", mustOldPassNewFail);
            return value;
        }

        int oldUnknown() {
            return columnTotal(oldConfusion, 3);
        }

        int candidateUnknown() {
            return columnTotal(newConfusion, 3);
        }

        private Map<String, Object> engine(int[][] confusion, int mustHits) {
            int total = total(confusion);
            int fixNowTotal = rowTotal(confusion, 0);
            int reviewTotal = rowTotal(confusion, 1);
            int okTotal = rowTotal(confusion, 2);
            int predictedFixNow = columnTotal(confusion, 0);
            int fixNowHits = confusion[0][0];
            int okFalsePositives = confusion[2][0] + confusion[2][1];
            Map<String, Object> result = new TreeMap<>();
            result.put("confusion", confusion);
            result.put("sampleSize", total);
            result.put("fixNowDenominator", fixNowTotal);
            result.put("reviewDenominator", reviewTotal);
            result.put("okDenominator", okTotal);
            result.put("fixNowRecall", rate(fixNowHits, fixNowTotal));
            result.put("fixNowPrecision", rate(fixNowHits, predictedFixNow));
            result.put("okFalsePositiveRate", rate(okFalsePositives, okTotal));
            result.put("fixNowPredictedAsReview", confusion[0][1]);
            result.put("fixNowPredictedAsOk", confusion[0][2]);
            result.put("fixNowPredictedUnknown", confusion[0][3]);
            result.put("unknownOutcomes", columnTotal(confusion, 3));
            result.put("recall", rate(fixNowHits, fixNowTotal));
            result.put("falsePositiveRate", rate(okFalsePositives, okTotal));
            result.put("accuracy", total == 0 ? null
                    : (double) (confusion[0][0] + confusion[1][1] + confusion[2][2]) / total);
            result.put("mustCatchPass", mustHits);
            result.put("mustCatchTotal", mustCatch);
            return result;
        }

        String row(String label) {
            Map<String, Object> old = engine(oldConfusion, oldMust);
            Map<String, Object> candidate = engine(newConfusion, newMust);
            return String.format(Locale.ROOT, "| %s | %d | %s | %s | %s | %s | %s | %d | %d | %n", label,
                    candidate.get("sampleSize"), formatRate(old.get("fixNowRecall")),
                    formatRate(candidate.get("fixNowRecall")), formatRate(old.get("okFalsePositiveRate")),
                    formatRate(candidate.get("okFalsePositiveRate")), ratio(newMust, mustCatch),
                    oldPassNewFail, highRiskToAcceptable);
        }

        private static int levelIndex(List<String> levels, String level) {
            int index = levels.indexOf(level);
            if (index < 0) {
                throw new IllegalArgumentException("Unknown predicted level: " + level);
            }
            return index;
        }

        private static int total(int[][] confusion) {
            return java.util.Arrays.stream(confusion).flatMapToInt(java.util.Arrays::stream).sum();
        }

        private static int rowTotal(int[][] confusion, int row) {
            return java.util.Arrays.stream(confusion[row]).sum();
        }

        private static int columnTotal(int[][] confusion, int column) {
            return java.util.Arrays.stream(confusion).mapToInt(row -> row[column]).sum();
        }

        private static Double rate(int part, int whole) {
            return whole == 0 ? null : (double) part / whole;
        }

        private static String formatRate(Object value) {
            return value == null ? "n/a" : String.format(Locale.ROOT, "%.1f%%", 100.0 * (Double) value);
        }

        private static String ratio(int part, int whole) {
            return whole == 0 ? "n/a" : String.format(Locale.ROOT, "%d/%d (%.1f%%)", part, whole, 100.0 * part / whole);
        }
    }

    private static String markdown(CatalogVersion version, int entries, String catalogSha256, int maxEntries,
                                   FamousEntitySnapshot famous, TrademarkRuleset ruleset,
                                   Map<String, Counts> byCase, Map<String, Counts> byProductType, Counts total,
                                   Map<HybridPolicy.Mode, Counts> trialTotals,
                                   List<Map<String, String>> changedDecisions) throws IOException {
        StringBuilder out = new StringBuilder();
        out.append("# Real-catalog evaluation: old scanner and Step5Scorer\n\n");
        out.append("Mode `REAL_CATALOG_AGGREGATE`. Parallel evaluation only.\n\n");
        out.append("- Configured hybrid mode: `").append(HybridPolicy.configuredMode()).append("` (default off)\n");
        out.append("- Catalog version: `").append(version.name()).append("` (").append(entries).append(" entries)\n");
        out.append("- Catalog content SHA-256: `").append(catalogSha256).append("`\n");
        out.append("- Entry guard: `").append(maxEntries).append("`; per-statement timeout: ")
                .append(STATEMENT_TIMEOUT_MS).append(" ms\n");
        out.append("- Famous-entity snapshot: `").append(famous.version()).append("`, ").append(famous.entityCount())
                .append(" entities\n");
        out.append("- Golden listings with UNKNOWN outcomes: old=").append(total.oldUnknown())
                .append(", Step5=").append(total.candidateUnknown()).append('\n');
        out.append("- Golden listings the old scanner labels correctly and the new scorer does not: ")
                .append(total.oldPassNewFail).append("\n\n");
        out.append("| case_type | golden n | Fix now recall old | Step5 | OK FP rate old | Step5 "
                + "| must-catch Step5 | old-correct/new-wrong | Fix now → OK |\n");
        out.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        byCase.forEach((caseType, counts) -> out.append(counts.row(caseType)));
        out.append(total.row("**all**"));
        out.append("\n| product_type | golden n | Fix now recall old | Step5 | OK FP rate old | Step5 "
                + "| must-catch Step5 | old-correct/new-wrong | Fix now → OK |\n");
        out.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        byProductType.forEach((productType, counts) -> out.append(counts.row(productType)));
        out.append("\n| option | Fix now recall | Fix now precision | OK FP rate | Fix now → Review | Fix now → OK "
                + "| UNKNOWN | must-catch pass | old-correct/new-wrong |\n");
        out.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        for (var entry : trialTotals.entrySet()) {
            Counts counts = entry.getValue();
            Map<String, Object> metrics = counts.engine(counts.newConfusion, counts.newMust);
            out.append("| ").append(entry.getKey() == HybridPolicy.Mode.OFF ? "Step5" : entry.getKey().name())
                    .append(" | ").append(Counts.formatRate(metrics.get("fixNowRecall")))
                    .append(" | ").append(Counts.formatRate(metrics.get("fixNowPrecision")))
                    .append(" | ").append(Counts.formatRate(metrics.get("okFalsePositiveRate")))
                    .append(" | ").append(metrics.get("fixNowPredictedAsReview"))
                    .append(" | ").append(metrics.get("fixNowPredictedAsOk"))
                    .append(" | ").append(metrics.get("unknownOutcomes"))
                    .append(" | ").append(Counts.ratio(counts.newMust, counts.mustCatch))
                    .append(" | ").append(counts.oldPassNewFail).append(" |\n");
        }

        Map<String, Object> structured = new TreeMap<>();
        structured.put("schemaVersion", 1);
        structured.put("evaluationMode", "REAL_CATALOG_AGGREGATE");
        structured.put("catalog", Map.of("version", version.name(), "entries", entries,
                "sha256", catalogSha256, "maxEntries", maxEntries,
                "statementTimeoutMs", STATEMENT_TIMEOUT_MS));
        structured.put("snapshot", Map.of("version", famous.version(), "sha256", famous.sha256()));
        structured.put("scorers", List.of("TrademarkScanner", "Step5Scorer/Step5bExtension"));
        structured.put("ruleset", Map.of("version", ruleset.version(), "sha256", ruleset.contentHash()));
        structured.put("expectedLevels", List.of(NOW, WATCH, OK));
        structured.put("predictedLevels", List.of(NOW, WATCH, OK, UNDETERMINED));
        structured.put("overall", total.aggregate());
        Map<String, Object> parallel = new TreeMap<>();
        trialTotals.forEach((mode, counts) -> parallel.put(mode.name(), counts.aggregate()));
        structured.put("parallelTrials", parallel);
        structured.put("configuredHybridMode", HybridPolicy.configuredMode().name());
        structured.put("changedDecisions", changedDecisions);
        structured.put("h3CategorySource", "old HIGH finding matched mark + packaged entity kind; uncategorized marks do not qualify");
        Map<String, Object> byCaseAggregate = new TreeMap<>();
        byCase.forEach((caseType, counts) -> byCaseAggregate.put(caseType, counts.aggregate()));
        structured.put("byCaseType", byCaseAggregate);
        Map<String, Object> byProductTypeAggregate = new TreeMap<>();
        byProductType.forEach((productType, counts) ->
                byProductTypeAggregate.put(productType, counts.aggregate()));
        structured.put("byProductType", byProductTypeAggregate);
        structured.put("releaseEligible", false);
        structured.put("releaseFailureReasons", List.of("This aggregate run cannot establish the synthetic release gate"));
        Map<String, String> fingerprints = new TreeMap<>();
        List<String> datasets = new ArrayList<>(GOLDEN_SETS);
        datasets.add(MUST_CATCH);
        datasets.add("known-gaps.jsonl");
        for (String file : datasets) {
            try (InputStream in = RealCatalogEval.class.getResourceAsStream("/matching/" + file)) {
                if (in == null) throw new IllegalStateException("Missing evaluation input: " + file);
                byte[] canonicalBytes = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                        .replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
                fingerprints.put(file, java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(canonicalBytes)));
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
        structured.put("datasetSha256", fingerprints);
        structured.put("syntheticKnownGapCount", readJsonl("known-gaps.jsonl").size());
        out.append("\n```json\n").append(JSON.writerWithDefaultPrettyPrinter()
                .with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsString(structured)).append("\n```\n");
        return out.toString().replace("\r\n", "\n");
    }

    private static void progress(String message) {
        System.out.println("[eval-real] " + message);
    }

    private static String required(Map<String, String> env, String name) {
        String value = env.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("environment variable " + name + " is required");
        }
        return value;
    }
}
