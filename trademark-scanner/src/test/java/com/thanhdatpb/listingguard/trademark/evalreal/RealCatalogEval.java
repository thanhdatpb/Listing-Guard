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
import java.util.ArrayList;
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
    private static final List<String> GOLDEN_SETS = List.of("amazon-us-pod-400.v4.jsonl",
            "amazon-us-pod-300-precision.v4.jsonl", "amazon-us-pod-hard-150.v1.1.jsonl");
    private static final String MUST_CATCH = "must-catch.jsonl";
    private static final ObjectMapper JSON = new ObjectMapper();

    private RealCatalogEval() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("usage: RealCatalogEval <report.md>   (database: LG_EVAL_DB_URL, LG_EVAL_DB_USER, "
                    + "LG_EVAL_DB_PASSWORD; optional LG_EVAL_CATALOG_VERSION, LG_EVAL_RULESET)");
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
            refuseWritableRole(connection);
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            CatalogVersion version = catalogVersion(connection, env.get("LG_EVAL_CATALOG_VERSION"));

            progress("reading the catalog");
            List<TrademarkRecord> records = new ArrayList<>();
            FuzzyTrademarkIndex index = readIndex(connection, version.id(), normalizer, records);
            if (records.isEmpty()) {
                throw new IllegalStateException("the catalog version has no entries");
            }
            progress("indexed " + records.size() + " entries");

            FamousEntitySnapshot famous = FamousEntitySnapshot.loadClasspath(
                    FamousEntitySnapshot.DEFAULT_RESOURCE, normalizer);
            Step5Scorer newScorer = new Step5Scorer(new FuzzyIndexMatcher(index, records, normalizer),
                    new GoodsRelatedness(), new UsptoStatusCodes(),
                    List.of(new Step5bExtension(normalizer, records, Step5bExtension.AS_OF,
                            KnownEnforcerLookup.EMPTY, famous, SongLyricLookup.EMPTY)),
                    famous);
            TrademarkScanner oldScanner = new TrademarkScanner(ruleset,
                    new ReadOnlyJdbcCatalog(connection, version.id(), version.name()));

            Map<String, Counts> byCase = new TreeMap<>();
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
                    byCase.computeIfAbsent(caseType(listing), ignored -> new Counts()).golden(expected, oldLevel, newLevel);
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

            Files.writeString(report, markdown(version, records.size(), famous, ruleset, byCase, total, trialTotals, changedDecisions), StandardCharsets.UTF_8);
            progress("wrote " + report);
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
        boolean named = requested != null && !requested.isBlank();
        String sql = "SELECT id, version FROM trademark_catalog_version "
                + (named ? "WHERE version = ?" : "WHERE version NOT ILIKE 'demo%' ORDER BY id DESC LIMIT 1");
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            if (named) {
                statement.setString(1, requested.strip());
            }
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException(named ? "the catalog version in LG_EVAL_CATALOG_VERSION does not exist"
                            : "the database has no catalog version");
                }
                return new CatalogVersion(rs.getLong(1), rs.getString(2));
            }
        }
    }

    private static FuzzyTrademarkIndex readIndex(Connection connection, long versionId, TextNormalizer normalizer,
                                                 List<TrademarkRecord> records) throws SQLException {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT display, nice_classes, status, drawing_code, register FROM trademark_entry "
                        + "WHERE catalog_version_id = ? ORDER BY id")) {
            statement.setLong(1, versionId);
            statement.setFetchSize(10_000);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String display = rs.getString("display");
                    List<String> tokens = display == null || display.isBlank() ? List.of() : normalizer.tokenTexts(display);
                    if (tokens.isEmpty()) {
                        continue;
                    }
                    int recordId = records.size() + 1;
                    builder.addMark(recordId, tokens);
                    String status = rs.getString("status");
                    boolean dead = "EXPIRED".equals(status) || "CANCELLED".equals(status);
                    String register = rs.getString("register");
                    records.add(new TrademarkRecord(recordId, display, "", "", classes(rs.getArray("nice_classes")), "",
                            dead ? "DEAD" : "LIVE", null, false, null, rs.getObject("drawing_code", Integer.class), null,
                            register == null ? null : MarkRegister.valueOf(register)));
                }
            }
        }
        return builder.build(versionId);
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
        int now;
        int oldNow;
        int newNow;
        int ok;
        int oldFalse;
        int newFalse;
        int mustCatch;
        int oldMust;
        int newMust;
        int oldPassNewFail;
        int mustOldPassNewFail;
        int undetermined;
        int oldWrongNewCorrect;
        int highRiskToAcceptable;
        final int[][] oldConfusion = new int[3][4];
        final int[][] newConfusion = new int[3][4];

        void golden(String expected, String oldLevel, String newLevel) {
            List<String> levels = List.of(NOW, WATCH, OK, UNDETERMINED);
            int expectedIndex = levels.indexOf(expected);
            oldConfusion[expectedIndex][levels.indexOf(oldLevel)]++;
            newConfusion[expectedIndex][levels.indexOf(newLevel)]++;
            if (!expected.equals(oldLevel) && expected.equals(newLevel)) oldWrongNewCorrect++;
            if (NOW.equals(expected) && OK.equals(newLevel)) highRiskToAcceptable++;
            if (UNDETERMINED.equals(oldLevel)) {
                undetermined++;
            }
            if (expected.equals(oldLevel) && !expected.equals(newLevel)) {
                oldPassNewFail++;
            }
            if (NOW.equals(expected)) {
                now++;
                oldNow += NOW.equals(oldLevel) ? 1 : 0;
                newNow += NOW.equals(newLevel) ? 1 : 0;
            } else if (OK.equals(expected)) {
                ok++;
                oldFalse += OK.equals(oldLevel) ? 0 : 1;
                newFalse += OK.equals(newLevel) ? 0 : 1;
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
            value.put("old", engine(oldConfusion, oldNow, oldFalse, oldMust));
            value.put("candidate", engine(newConfusion, newNow, newFalse, newMust));
            value.put("oldCorrectNewWrong", oldPassNewFail);
            value.put("oldWrongNewCorrect", oldWrongNewCorrect);
            value.put("highRiskToAcceptable", highRiskToAcceptable);
            value.put("mustCatchOldCorrectNewWrong", mustOldPassNewFail);
            return value;
        }

        private Map<String, Object> engine(int[][] confusion, int hits, int falsePositives, int mustHits) {
            int total = java.util.Arrays.stream(confusion).flatMapToInt(java.util.Arrays::stream).sum();
            Map<String, Object> result = new TreeMap<>();
            result.put("confusion", confusion);
            result.put("recall", now == 0 ? null : (double) hits / now);
            result.put("falsePositiveRate", ok == 0 ? null : (double) falsePositives / ok);
            result.put("accuracy", total == 0 ? null
                    : (double) (confusion[0][0] + confusion[1][1] + confusion[2][2]) / total);
            result.put("mustCatchPass", mustHits);
            result.put("mustCatchTotal", mustCatch);
            return result;
        }

        String row(String label) {
            return String.format(Locale.ROOT, "| %s | %s | %s | %s | %s | %s | %s | %d |%n", label,
                    ratio(oldNow, now), ratio(newNow, now), ratio(oldFalse, ok), ratio(newFalse, ok),
                    ratio(oldMust, mustCatch), ratio(newMust, mustCatch), mustOldPassNewFail);
        }

        private static String ratio(int part, int whole) {
            return whole == 0 ? "n/a" : String.format(Locale.ROOT, "%d/%d (%.1f%%)", part, whole, 100.0 * part / whole);
        }
    }

    private static String markdown(CatalogVersion version, int entries, FamousEntitySnapshot famous,
                                   TrademarkRuleset ruleset, Map<String, Counts> byCase, Counts total,
                                   Map<HybridPolicy.Mode, Counts> trialTotals,
                                   List<Map<String, String>> changedDecisions) throws IOException {
        StringBuilder out = new StringBuilder();
        out.append("# Real-catalog evaluation: old scanner and Step5Scorer\n\n");
        out.append("Mode `REAL_CATALOG_AGGREGATE`. Parallel evaluation only.\n\n");
        out.append("- Configured hybrid mode: `").append(HybridPolicy.configuredMode()).append("` (default off)\n");
        out.append("- Catalog version: `").append(version.name()).append("` (").append(entries).append(" entries)\n");
        out.append("- Famous-entity snapshot: `").append(famous.version()).append("`, ").append(famous.entityCount())
                .append(" entities\n");
        out.append("- Golden listings on which the old scanner returned UNKNOWN: ").append(total.undetermined).append('\n');
        out.append("- Golden listings the old scanner labels correctly and the new scorer does not: ")
                .append(total.oldPassNewFail).append("\n\n");
        out.append("| case_type | Recall \"Cần sửa ngay\" old | new | FP on \"Ổn\" old | new | Must-catch old | new "
                + "| Must-catch old pass, new fail |\n");
        out.append("|---|---:|---:|---:|---:|---:|---:|---:|\n");
        byCase.forEach((caseType, counts) -> out.append(counts.row(caseType)));
        out.append(total.row("**all**"));
        out.append("\n| option | high-risk recall | FP on Ổn | accuracy | must-catch pass |\n");
        out.append("|---|---:|---:|---:|---:|\n");
        for (var entry : trialTotals.entrySet()) {
            Counts counts = entry.getValue();
            int[][] confusion = counts.newConfusion;
            int totalCases = java.util.Arrays.stream(confusion).flatMapToInt(java.util.Arrays::stream).sum();
            int correct = confusion[0][0] + confusion[1][1] + confusion[2][2];
            out.append("| ").append(entry.getKey() == HybridPolicy.Mode.OFF ? "Step5" : entry.getKey().name())
                    .append(" | ").append(Counts.ratio(counts.newNow, counts.now))
                    .append(" | ").append(Counts.ratio(counts.newFalse, counts.ok))
                    .append(" | ").append(totalCases == 0 ? "n/a" :
                            String.format(Locale.ROOT, "%.1f%%", 100.0 * correct / totalCases))
                    .append(" | ").append(Counts.ratio(counts.newMust, counts.mustCatch)).append(" |\n");
        }

        Map<String, Object> structured = new TreeMap<>();
        structured.put("schemaVersion", 1);
        structured.put("evaluationMode", "REAL_CATALOG_AGGREGATE");
        structured.put("catalog", Map.of("version", version.name(), "entries", entries));
        structured.put("snapshot", Map.of("version", famous.version(), "sha256", famous.sha256()));
        structured.put("scorers", List.of("TrademarkScanner", "Step5Scorer/Step5bExtension"));
        structured.put("ruleset", Map.of("version", ruleset.version(), "sha256", ruleset.contentHash()));
        structured.put("expectedLevels", List.of(NOW, WATCH, OK));
        structured.put("predictedLevels", List.of(NOW, WATCH, OK, UNDETERMINED));
        structured.put("overall", total.aggregate());
        Map<String, Object> parallel = new TreeMap<>();
        trialTotals.forEach((mode, counts) -> parallel.put(mode.name(), counts.aggregate().get("candidate")));
        structured.put("parallelTrials", parallel);
        structured.put("configuredHybridMode", HybridPolicy.configuredMode().name());
        structured.put("changedDecisions", changedDecisions);
        structured.put("h3CategorySource", "old HIGH finding matched mark + packaged entity kind; uncategorized marks do not qualify");
        Map<String, Object> byCaseAggregate = new TreeMap<>();
        byCase.forEach((caseType, counts) -> byCaseAggregate.put(caseType, counts.aggregate()));
        structured.put("byCaseType", byCaseAggregate);
        structured.put("releaseEligible", false);
        structured.put("releaseFailureReasons", List.of("This aggregate run cannot establish the synthetic release gate"));
        Map<String, String> fingerprints = new TreeMap<>();
        List<String> datasets = new ArrayList<>(GOLDEN_SETS);
        datasets.add(MUST_CATCH);
        datasets.add("known-gaps.jsonl");
        for (String file : datasets) {
            try (InputStream in = RealCatalogEval.class.getResourceAsStream("/matching/" + file)) {
                if (in == null) throw new IllegalStateException("Missing evaluation input: " + file);
                fingerprints.put(file, java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(in.readAllBytes())));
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
