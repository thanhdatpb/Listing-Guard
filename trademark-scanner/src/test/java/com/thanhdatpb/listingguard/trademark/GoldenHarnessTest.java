package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntityLookup;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntitySnapshot;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.KnownEnforcerLookup;
import com.thanhdatpb.listingguard.trademark.catalog.SongLyricEntry;
import com.thanhdatpb.listingguard.trademark.catalog.SongLyricLookup;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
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
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Golden harness for the trademark matching core v1 (ADR-095).
 *
 * <p>Two-layer gate:
 * <ol>
 *   <li>Layer 1 (must-catch): per-case test over {@code must-catch.jsonl} with known-gaps.jsonl.
 *       Every id in must-catch that is NOT in known-gaps must pass. An id in known-gaps that now passes
 *       fails the test (known-gaps must only shrink). known-gaps may only shrink, never grow.
 *       Reports counts: must-catch total, passing, known gaps, by case_type.
 *   <li>Layer 2 (aggregate): per-level metrics over the three golden sets ({@code amazon-us-pod-400.v4.jsonl},
 *       {@code amazon-us-pod-300-precision.v4.jsonl}, {@code amazon-us-pod-hard-150.v1.1.jsonl}) with the brand register.
 *       Gates: recall(Cần sửa ngay) drop > 2 pts → fail; false-positive rate on Ổn rise > 2 pts → fail.
 * </ol>
 *
 * <p>Also runs {@code find_conflicts.v1.2.py} on the datasets (expect 0 errors).
 */
class GoldenHarnessTest {

    private static final String DIR = "matching/";
    private static final String MAIN = "amazon-us-pod-400.v4.jsonl";
    private static final String PRECISION = "amazon-us-pod-300-precision.v4.jsonl";
    private static final String HARD = "amazon-us-pod-hard-150.v1.1.jsonl";
    private static final String MUST_CATCH = "must-catch.jsonl";
    private static final String KNOWN_GAPS = "known-gaps.jsonl";
    private static final String REFERENCE_REGISTER = "eval/synthetic/reference-register.txt";

    private static final String NOW = "Cần sửa ngay";
    private static final String WATCH = "Nên xem";
    private static final String OK = "Ổn";
    private static final List<String> LEVELS = List.of(NOW, WATCH, OK);

    // Baseline from docs/matching/baseline.md (brand register, all sets combined)
    private static final double BASELINE_RECALL_NOW = 54.0;
    private static final double BASELINE_FP_RATE_OK = 38.5;

    private final TrademarkRuleset ruleset = TestRulesets.shipped();
    private final TextNormalizer normalizer = new TextNormalizer(ruleset.normalization());

    private record Listing(String id, String title, List<String> bullets, String description, String searchTerms,
                           String brand, String expected, String caseType, String markText, String markOwner,
                           String reason, String confidence, String location, String imageText,
                           Boolean needsLookup, List<String> reasonCodes) {

        TrademarkCheckInput input() {
            return new TrademarkCheckInput(title, List.of(), bullets, description, brand, null, searchTerms, null);
        }
    }

    private record Outcome(Listing listing, String actual, String newActual, List<Step5Finding> newFindings,
                           String productionActual, List<Step5Finding> productionFindings) {
    }

    private record MustCatchStats(Map<String, Integer> totalByCase, Map<String, Integer> oldPassByCase,
                                  Map<String, Integer> newPassByCase, Map<String, Integer> knownGapByCase,
                                  Set<String> oldUnexpectedFails, Set<String> oldPassingGaps,
                                  Set<String> newPassingGaps, Set<String> oldPassNewFails) {
    }

    private record CaseMetrics(long totalNow, long oldHitNow, long newHitNow, long totalOk,
                               long oldFalsePositives, long newFalsePositives) {
        CaseMetrics add(Listing listing, String oldActual, String newActual) {
            long now = totalNow;
            long oldHits = oldHitNow;
            long newHits = newHitNow;
            long ok = totalOk;
            long oldFp = oldFalsePositives;
            long newFp = newFalsePositives;
            if (NOW.equals(listing.expected())) {
                now++;
                if (NOW.equals(oldActual)) oldHits++;
                if (NOW.equals(newActual)) newHits++;
            } else if (OK.equals(listing.expected())) {
                ok++;
                if (!OK.equals(oldActual)) oldFp++;
                if (!OK.equals(newActual)) newFp++;
            }
            return new CaseMetrics(now, oldHits, newHits, ok, oldFp, newFp);
        }

        String oldRecall() { return percentage(oldHitNow, totalNow); }
        String newRecall() { return percentage(newHitNow, totalNow); }
        String oldFpRate() { return percentage(oldFalsePositives, totalOk); }
        String newFpRate() { return percentage(newFalsePositives, totalOk); }

        private static String percentage(long numerator, long denominator) {
            return denominator == 0 ? "n/a" : String.format(Locale.ROOT, "%.1f%%", 100.0 * numerator / denominator);
        }
    }

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void layer1_mustCatchWithKnownGaps() throws IOException {
        Set<String> knownGaps = new LinkedHashSet<>();
        for (JsonNode node : readJsonl(KNOWN_GAPS)) {
            knownGaps.add(node.path("id").asText());
        }

        TrademarkScanner scanner = brandRegister();
        MustCatchStats stats = mustCatchStats(scanner, shadowScorer(), knownGaps);
        int total = stats.totalByCase().values().stream().mapToInt(Integer::intValue).sum();
        int pass = stats.oldPassByCase().values().stream().mapToInt(Integer::intValue).sum();
        int newPass = stats.newPassByCase().values().stream().mapToInt(Integer::intValue).sum();
        int knownGapCount = stats.knownGapByCase().values().stream().mapToInt(Integer::intValue).sum();

        System.out.println("=== LAYER 1 MUST-CATCH REPORT ===");
        System.out.printf("Total must-catch: %d%n", total);
        System.out.printf("Old pass (not in known-gaps): %d%n", pass);
        System.out.printf("New pass (not in known-gaps): %d%n", newPass);
        System.out.printf("Known gaps: %d%n", knownGapCount);
        System.out.printf("Old unexpected fails (also missed by new): %d%n", stats.oldUnexpectedFails().size());
        System.out.println("\ncase_type | old pass | new pass | known-gaps");
        for (String ct : new TreeMap<>(stats.totalByCase()).keySet()) {
            System.out.printf("%s | %d | %d | %d%n", ct, stats.oldPassByCase().getOrDefault(ct, 0),
                    stats.newPassByCase().getOrDefault(ct, 0), stats.knownGapByCase().getOrDefault(ct, 0));
        }
        System.out.printf("\nSummary: old-pass=%d, new-pass=%d, known-gaps=%d, old-unexpected=%d (total=%d)%n",
                pass, newPass, knownGapCount, stats.oldUnexpectedFails().size(), total);

        if (!stats.oldPassNewFails().isEmpty()) {
            System.out.println("OLD PASS / NEW FAIL: " + String.join("; ", stats.oldPassNewFails()));
        }
        if (!stats.oldUnexpectedFails().isEmpty()) {
            System.out.println("OLD UNEXPECTED: " + String.join("; ", stats.oldUnexpectedFails()));
        }
        if (!stats.oldPassingGaps().isEmpty()) {
            fail("The following old known-gap ids now pass - they must be removed from known-gaps.jsonl: "
                    + String.join(", ", stats.oldPassingGaps()));
        }
        if (!stats.newPassingGaps().isEmpty()) {
            fail("The following new-scorer known-gap ids now pass - remove them from known-gaps.jsonl: "
                    + String.join(", ", stats.newPassingGaps()));
        }
        if (!stats.oldUnexpectedFails().isEmpty()) {
            fail("Unexpected failures missed by both scorers: " + String.join("; ", stats.oldUnexpectedFails()));
        }
    }

    @Test
    void newScorerMissesNoIdOldScorerCatches() throws IOException {
        Set<String> knownGaps = readJsonl(KNOWN_GAPS).stream()
                .map(node -> node.path("id").asText())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        MustCatchStats stats = mustCatchStats(brandRegister(), shadowScorer(), knownGaps);

        assertThat(stats.oldPassNewFails())
                .as("new scorer must not miss an id caught by the old scorer")
                .isEmpty();
    }

    @Test
    void layer2_aggregateGateOnGoldenSets() throws IOException {
        // Run on all three golden sets with the brand register
        Map<String, List<Listing>> all = new LinkedHashMap<>();
        all.put("main-400", readGolden(MAIN));
        all.put("precision-300", readGolden(PRECISION));
        all.put("hard-150", readGolden(HARD));

        TrademarkScanner scanner = brandRegister();
        Step5Scorer newScorer = shadowScorer();
        FamousEntitySnapshot productionSnapshot = FamousEntitySnapshot.loadClasspath(
                FamousEntitySnapshot.DEFAULT_RESOURCE, normalizer);
        Step5Scorer productionScorer = productionEquivalentScorer(productionSnapshot);

        // Aggregate counters across all sets
        long totalNow = 0, totalOk = 0;
        long hitNow = 0, fpOk = 0;
        Map<String, CaseMetrics> fixtureMetricsByCase = new TreeMap<>();
        Map<String, CaseMetrics> productionMetricsByCase = new TreeMap<>();
        Set<String> allOldPassNewFails = new LinkedHashSet<>();
        List<Outcome> allOutcomes = new ArrayList<>();

        for (Map.Entry<String, List<Listing>> entry : all.entrySet()) {
            List<Outcome> outcomes = scan(scanner, newScorer, productionScorer, entry.getValue());
            allOutcomes.addAll(outcomes);

            for (Outcome o : outcomes) {
                if (o.actual().equals(o.listing().expected()) && !o.newActual().equals(o.listing().expected())) {
                    allOldPassNewFails.add(o.listing().id() + "(expected=" + o.listing().expected()
                            + ", old=" + o.actual() + ", new=" + o.newActual() + ")");
                }
                if (o.listing().expected().equals(NOW)) {
                    totalNow++;
                    if (o.actual().equals(NOW)) hitNow++;
                } else if (o.listing().expected().equals(OK)) {
                    totalOk++;
                    if (!o.actual().equals(OK)) fpOk++;
                }
                fixtureMetricsByCase.compute(o.listing().caseType(), (ignored, metrics) ->
                        (metrics == null ? new CaseMetrics(0, 0, 0, 0, 0, 0) : metrics)
                                .add(o.listing(), o.actual(), o.newActual()));
                productionMetricsByCase.compute(o.listing().caseType(), (ignored, metrics) ->
                        (metrics == null ? new CaseMetrics(0, 0, 0, 0, 0, 0) : metrics)
                                .add(o.listing(), o.actual(), o.productionActual()));
            }
        }

        double recallNow = totalNow > 0 ? 100.0 * hitNow / totalNow : 0;
        double fpRateOk = totalOk > 0 ? 100.0 * fpOk / totalOk : 0;
        double fixtureRecallNow = recall(fixtureMetricsByCase);
        double fixtureFpRateOk = falsePositiveRate(fixtureMetricsByCase);
        double productionRecallNow = recall(productionMetricsByCase);
        double productionFpRateOk = falsePositiveRate(productionMetricsByCase);

        System.out.printf("[GOLDEN GATE] old recall(Cần sửa ngay)=%.1f%% (baseline %.1f%%), "
                        + "old FP rate(Ổn)=%.1f%% (baseline %.1f%%); production-equivalent new recall=%.1f%%, "
                        + "FP rate=%.1f%%; fixture new recall=%.1f%%, FP rate=%.1f%%%n",
                recallNow, BASELINE_RECALL_NOW, fpRateOk, BASELINE_FP_RATE_OK,
                productionRecallNow, productionFpRateOk, fixtureRecallNow, fixtureFpRateOk);
        if (!allOldPassNewFails.isEmpty()) {
            System.out.println("LAYER 2 OLD PASS / NEW FAIL: " + String.join("; ", allOldPassNewFails));
        }

        // Gate: recall drop > 2 pts → fail
        if (recallNow < BASELINE_RECALL_NOW - 2.0) {
            fail(String.format("Recall Cần sửa ngay dropped from %.1f%% to %.1f%% (> 2 pts)", BASELINE_RECALL_NOW, recallNow));
        }
        // Gate: FP rate on Ổn rise > 2 pts → fail
        if (fpRateOk > BASELINE_FP_RATE_OK + 2.0) {
            fail(String.format("False-positive rate on Ổn rose from %.1f%% to %.1f%% (> 2 pts)", BASELINE_FP_RATE_OK, fpRateOk));
        }

        Set<String> knownGaps = readJsonl(KNOWN_GAPS).stream()
                .map(node -> node.path("id").asText()).collect(Collectors.toCollection(LinkedHashSet::new));
        MustCatchStats fixtureMustCatch = mustCatchStats(scanner, newScorer, knownGaps);
        MustCatchStats productionMustCatch = mustCatchStats(scanner, productionScorer, knownGaps);
        printShadowTable("PRODUCTION-EQUIVALENT (headline)", productionMetricsByCase, productionMustCatch);
        printShadowTable("FIXTURE (circular diagnostic)", fixtureMetricsByCase, fixtureMustCatch);
        printGenericWordTrapFalsePositives(allOutcomes);

        if (!fixtureMustCatch.oldPassingGaps().isEmpty()) {
            fail("The following old known-gap ids now pass - they must be removed from known-gaps.jsonl: "
                    + String.join(", ", fixtureMustCatch.oldPassingGaps()));
        }
        if (!fixtureMustCatch.newPassingGaps().isEmpty()) {
            fail("The following new-scorer known-gap ids now pass - remove them from known-gaps.jsonl: "
                    + String.join(", ", fixtureMustCatch.newPassingGaps()));
        }

        // Write report for review
        writeGoldenReport(recallNow, fpRateOk, productionRecallNow, productionFpRateOk,
                fixtureRecallNow, fixtureFpRateOk, productionSnapshot);
    }

    private double recall(Map<String, CaseMetrics> metricsByCase) {
        long hits = metricsByCase.values().stream().mapToLong(CaseMetrics::newHitNow).sum();
        long total = metricsByCase.values().stream().mapToLong(CaseMetrics::totalNow).sum();
        return total == 0 ? 0 : 100.0 * hits / total;
    }

    private double falsePositiveRate(Map<String, CaseMetrics> metricsByCase) {
        long falsePositives = metricsByCase.values().stream().mapToLong(CaseMetrics::newFalsePositives).sum();
        long total = metricsByCase.values().stream().mapToLong(CaseMetrics::totalOk).sum();
        return total == 0 ? 0 : 100.0 * falsePositives / total;
    }

    private void printShadowTable(String label, Map<String, CaseMetrics> metricsByCase, MustCatchStats mustCatch) {
        System.out.println("\n=== LAYER 2 SHADOW: " + label + " ===");
        System.out.println("case_type | recall Cần sửa ngay old | new | FP Ổn old | new | must-catch old/new | known-gaps");
        metricsByCase.forEach((caseType, metrics) -> System.out.printf("%s | %s | %s | %s | %s | %d/%d | %d%n",
                caseType.isBlank() ? "(blank)" : caseType,
                metrics.oldRecall(), metrics.newRecall(), metrics.oldFpRate(), metrics.newFpRate(),
                mustCatch.oldPassByCase().getOrDefault(caseType, 0),
                mustCatch.newPassByCase().getOrDefault(caseType, 0),
                mustCatch.knownGapByCase().getOrDefault(caseType, 0)));
        System.out.printf("aggregate | %.1f%% | %.1f%% | %.1f%% | %.1f%% | %d/%d | %d%n",
                recallOld(metricsByCase), recall(metricsByCase),
                falsePositiveRateOld(metricsByCase), falsePositiveRate(metricsByCase),
                mustCatch.oldPassByCase().values().stream().mapToInt(Integer::intValue).sum(),
                mustCatch.newPassByCase().values().stream().mapToInt(Integer::intValue).sum(),
                mustCatch.knownGapByCase().values().stream().mapToInt(Integer::intValue).sum());
    }

    private double recallOld(Map<String, CaseMetrics> metricsByCase) {
        long hits = metricsByCase.values().stream().mapToLong(CaseMetrics::oldHitNow).sum();
        long total = metricsByCase.values().stream().mapToLong(CaseMetrics::totalNow).sum();
        return total == 0 ? 0 : 100.0 * hits / total;
    }

    private double falsePositiveRateOld(Map<String, CaseMetrics> metricsByCase) {
        long falsePositives = metricsByCase.values().stream().mapToLong(CaseMetrics::oldFalsePositives).sum();
        long total = metricsByCase.values().stream().mapToLong(CaseMetrics::totalOk).sum();
        return total == 0 ? 0 : 100.0 * falsePositives / total;
    }

    private void printGenericWordTrapFalsePositives(List<Outcome> outcomes) {
        System.out.println("\n=== GENERIC_WORD_TRAP PRODUCTION-EQUIVALENT FALSE POSITIVES ===");
        System.out.println("id | mark matched | rule path | level");
        int rows = 0;
        for (Outcome outcome : outcomes) {
            Listing listing = outcome.listing();
            if (!"generic_word_trap".equals(listing.caseType()) || !OK.equals(listing.expected())
                    || OK.equals(outcome.productionActual())) {
                continue;
            }
            rows++;
            List<Step5Finding> offenders = outcome.productionFindings().stream()
                    .filter(finding -> !OK.equals(finding.level()))
                    .toList();
            if (offenders.isEmpty()) {
                System.out.printf("%s | (no finding) | aggregate level | %s%n",
                        listing.id(), outcome.productionActual());
            } else {
                for (Step5Finding finding : offenders) {
                    System.out.printf("%s | %s | %s | %s%n", listing.id(), finding.mark(),
                            rulePath(finding), finding.level());
                }
            }
        }
        System.out.println("Rows: " + rows);
    }

    private String rulePath(Step5Finding finding) {
        String reason = finding.reason();
        if (reason.contains("Từ thông dụng")) return "W3_SCOWL_COMMON_WORD";
        if (reason.contains("nghĩa thường")) return "STEP6_ORDINARY_CUE";
        if (reason.contains("chủ sở hữu")) return "STEP6_OWNER_CUE";
        if (reason.contains("nổi bật")) return "R3_FAMOUS_MARK/W7";
        if (reason.contains("trùng nhóm hàng")) return "R1_SAME_CLASS";
        if (reason.contains("nêu sản phẩm")) return "R2_GOODS_TEXT";
        if (reason.contains("nhóm hàng POD")) return "R4_MERCH_GROUP";
        if (reason.contains("Dịch vụ nhóm 35")) return "R5_CLASS_35_FEATURING";
        if (reason.contains("không trùng nhóm hàng")) return "R6_DEFAULT";
        return "CORE_" + finding.matchType().name();
    }

    @Test
    void findConflictsScriptPasses() throws IOException, InterruptedException {
        Path script = Path.of("trademark-scanner/src/test/resources/matching/find_conflicts.v1.2.py");
        Path dataDir = Path.of("trademark-scanner/src/test/resources/matching");
        if (!Files.exists(script)) {
            script = Path.of("../" + script);
            dataDir = Path.of("../" + dataDir);
        }
        if (!Files.exists(script)) {
            script = Path.of(script.toString().replace("trademark-scanner/", ""));
        }

        List<String> interpreter = findPythonInterpreter(pythonCandidates());
        List<String> command = new ArrayList<>(interpreter);
        command.add(script.toString());
        command.add("--data-dir");
        command.add(dataDir.toString());
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = proc.waitFor();

        System.out.println("Python conflict audit command: " + command);
        System.out.println(output);

        if (exit != 0) {
            fail("find_conflicts.v1.2.py failed with exit code " + exit + "\n" + output);
        }
        if (!output.contains("Total conflicts: 0")) {
            fail("find_conflicts.v1.2.py reported conflicts:\n" + output);
        }
    }

    @Test
    void pythonInterpreterDiscoveryFallsBackAndFailsWhenUnavailable() throws InterruptedException {
        List<String> available = findPythonInterpreter(pythonCandidates());
        List<String> missing = List.of("listing-guard-nonexistent-python-interpreter");
        assertThat(findPythonInterpreter(List.of(missing, available))).isEqualTo(available);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> findPythonInterpreter(List.of(missing)));
    }

    private static List<List<String>> pythonCandidates() {
        List<List<String>> candidates = new ArrayList<>();
        candidates.add(List.of("python3"));
        candidates.add(List.of("python"));
        if (System.getProperty("os.name").startsWith("Windows")) {
            candidates.add(List.of("py", "-3"));
        }
        return candidates;
    }

    private static List<String> findPythonInterpreter(List<List<String>> candidates) throws InterruptedException {
        for (List<String> candidate : candidates) {
            List<String> versionCommand = new ArrayList<>(candidate);
            versionCommand.add("--version");
            try {
                ProcessBuilder pb = new ProcessBuilder(versionCommand).redirectErrorStream(true);
                Process process = pb.start();
                String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (process.waitFor() == 0 && output.startsWith("Python 3.")) {
                    return candidate;
                }
            } catch (IOException ignored) {
                // Try the next interpreter on PATH.
            }
        }
        throw new IllegalStateException("Python 3 is required for find_conflicts.v1.2.py; tried " + candidates);
    }

    private List<JsonNode> readJsonl(String file) throws IOException {
        var lines = TestRulesets.text(DIR + file).lines()
                .filter(line -> !line.isBlank())
                .toList();
        return lines.stream()
                .map(line -> {
                    try {
                        return json.readTree(line);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                })
                .toList();
    }

    private List<Listing> readGolden(String file) throws IOException {
        return TestRulesets.text(DIR + file).lines()
                .filter(line -> !line.isBlank())
                .map(line -> {
                    try {
                        return parseListing(json.readTree(line));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                })
                .toList();
    }

    private Listing parseListing(JsonNode node) {
        String id = node.path("id").asText();
        String title = node.path("title").asText();
        List<String> bullets = new ArrayList<>();
        node.path("bullets").forEach(b -> bullets.add(b.asText()));
        String description = node.path("description").asText("");
        String searchTerms = node.path("search_terms").asText("");
        String brand = node.path("brand").asText("");
        String expected = node.path("expected_level").asText();
        String caseType = node.path("case_type").asText("");
        String markText = node.path("mark_text").isNull() ? null : node.path("mark_text").asText();
        String markOwner = node.path("mark_owner").asText("");
        String reason = node.path("reason").asText("");
        String confidence = node.path("label_confidence").asText("");
        String location = node.path("location").asText("");
        String imageText = node.path("image_text").asText("");
        Boolean needsLookup = node.path("needs_lookup").isNull() ? null : node.path("needs_lookup").asBoolean();
        List<String> reasonCodes = new ArrayList<>();
        node.path("reason_codes").forEach(c -> reasonCodes.add(c.asText()));

        return new Listing(id, title, bullets, description, searchTerms, brand, expected, caseType,
                markText, node.path("mark_owner").asText(""), reason, confidence,
                location, imageText, needsLookup, reasonCodes);
    }

    private String levelOf(TrademarkResult result) {
        return switch (result.riskLevel()) {
            case HIGH -> NOW;
            case MEDIUM -> WATCH;
            case LOW -> OK;
            case UNKNOWN -> throw new IllegalStateException("level not determined");
        };
    }

    private List<Outcome> scan(TrademarkScanner scanner, Step5Scorer newScorer,
                               Step5Scorer productionScorer, List<Listing> listings) {
        return listings.parallelStream().map(listing -> {
            TrademarkResult result = scanner.scan(listing.input());
            assertThat(result.completeness()).as(listing.id()).isEqualTo(Completeness.COMPLETE);
            String actual = levelOf(result);
            List<Step5Finding> newFindings = scoreListing(newScorer, listing);
            List<Step5Finding> productionFindings = scoreListing(productionScorer, listing);
            return new Outcome(listing, actual, newScorer.overallLevel(newFindings).vietnamese(), newFindings,
                    productionScorer.overallLevel(productionFindings).vietnamese(), productionFindings);
        }).toList();
    }

    private MustCatchStats mustCatchStats(TrademarkScanner scanner, Step5Scorer newScorer, Set<String> knownGaps) {
        Map<String, Integer> totalByCase = new TreeMap<>();
        Map<String, Integer> oldPassByCase = new TreeMap<>();
        Map<String, Integer> newPassByCase = new TreeMap<>();
        Map<String, Integer> knownGapByCase = new TreeMap<>();
        Set<String> oldUnexpectedFails = new LinkedHashSet<>();
        Set<String> oldPassingGaps = new LinkedHashSet<>();
        Set<String> newPassingGaps = new LinkedHashSet<>();
        Set<String> oldPassNewFails = new LinkedHashSet<>();

        try {
            for (JsonNode node : readJsonl(MUST_CATCH)) {
                Listing listing = parseListing(node);
                String caseType = listing.caseType();
                totalByCase.merge(caseType, 1, Integer::sum);
                boolean knownGap = knownGaps.contains(listing.id());
                if (knownGap) {
                    knownGapByCase.merge(caseType, 1, Integer::sum);
                }

                TrademarkResult oldResult = scanner.scan(listing.input());
                assertThat(oldResult.completeness()).as(listing.id()).isEqualTo(Completeness.COMPLETE);
                String oldActual = levelOf(oldResult);
                List<Step5Finding> newFindings = scoreListing(newScorer, listing);
                String newActual = newScorer.overallLevel(newFindings).vietnamese();
                boolean oldPass = listing.expected().equals(oldActual);
                boolean newPass = listing.expected().equals(newActual);

                if (oldPass && !knownGap) oldPassByCase.merge(caseType, 1, Integer::sum);
                if (newPass && !knownGap) newPassByCase.merge(caseType, 1, Integer::sum);
                if (knownGap && oldPass) oldPassingGaps.add(listing.id());
                if (knownGap && newPass) newPassingGaps.add(listing.id());
                if (!knownGap && !oldPass && !newPass) {
                    oldUnexpectedFails.add(listing.id() + "(" + caseType + ": expected=" + listing.expected()
                            + ", old=" + oldActual + ", new=" + newActual + ")");
                }
                if (!knownGap && oldPass && !newPass) {
                    oldPassNewFails.add(listing.id() + "(" + caseType + ": expected=" + listing.expected()
                            + ", new=" + newActual + ")");
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new MustCatchStats(totalByCase, oldPassByCase, newPassByCase, knownGapByCase,
                oldUnexpectedFails, oldPassingGaps, newPassingGaps, oldPassNewFails);
    }

    private Step5Scorer shadowScorer() throws IOException {
        return shadowScorer(true);
    }

    /** Uses only the packaged Wikidata snapshot; production has no bulk lyric-line source. */
    private Step5Scorer productionEquivalentScorer(FamousEntitySnapshot snapshot) throws IOException {
        return shadowScorer(false, snapshot);
    }

    private Step5Scorer shadowScorer(boolean fixtureSignals) throws IOException {
        return shadowScorer(fixtureSignals, FamousEntityLookup.EMPTY);
    }

    private Step5Scorer shadowScorer(boolean fixtureSignals, FamousEntityLookup productionFamousLookup)
            throws IOException {
        FuzzyTrademarkIndex.Builder indexBuilder = new FuzzyTrademarkIndex.Builder();
        List<TrademarkRecord> records = new ArrayList<>();
        Set<String> famousPhrases = Set.of("star wars", "harry potter", "mickey mouse", "minnie mouse",
                "walt disney", "disney princess", "vans off the wall", "hello kitty", "jurassic park",
                "game of thrones", "stranger things", "the beatles", "pokemon go", "dragon ball",
                "life is good");
        Set<String> referenceFamous = famousReferenceMarks();
        Set<String> famousMarks = new LinkedHashSet<>(referenceFamous);
        famousMarks.addAll(famousPhrases);
        Set<String> indexedMarks = new LinkedHashSet<>();

        int recordId = 1;
        List<String> shadowMarks = new ArrayList<>(brandMarks());
        shadowMarks.addAll(List.of(
                "Prince", "Galaxy S24 Ultra", "Cocca-Cola", "Ohio State Football",
                "Work Hard Play Hard", "Three Stripes", "A D I D A S", "Super Saiyan", "Born in the USA",
                "Go Gators", "Michael Jordan", "Youll Never Walk Alone", "Zendaya",
                "Bama Football", "Hey Jude, do not make it bad", "Expecto Patronum", "Fight On",
                "Official iPhone 15", "iphone 15 case", "stanley tumbler", "iPaid Too Much",
                "Eye of the tiger", "Take on me"));
        for (String displayMark : shadowMarks) {
            List<String> tokens = normalizer.tokenTexts(displayMark);
            if (tokens.isEmpty()) continue;
            String normalized = normalizer.normalizeMark(displayMark);
            if (!indexedMarks.add(normalized)) continue;
            indexBuilder.addMark(recordId, tokens);
            records.add(new TrademarkRecord(recordId, displayMark, String.format(Locale.ROOT, "SYN-%06d", recordId),
                    "Synthetic reference register", List.of(25), "", "LIVE", LocalDate.of(2026, 12, 14), false));
            recordId++;
        }
        FamousEntityLookup famousLookup = fixtureSignals ? shadowFamousLookup(famousMarks) : productionFamousLookup;
        SongLyricLookup songLookup = fixtureSignals ? shadowLyricLookup() : SongLyricLookup.EMPTY;
        Step5bExtension extension = new Step5bExtension(normalizer, records, Step5bExtension.AS_OF,
                KnownEnforcerLookup.EMPTY, famousLookup, songLookup);
        return new Step5Scorer(new FuzzyIndexMatcher(indexBuilder.build(1L), records, normalizer),
                new GoodsRelatedness(), new UsptoStatusCodes(),
                List.of(extension), famousLookup);
    }

    /**
     * No lyric database exists in this repository (ADR-095 extension point only). This is a small
     * synthetic song list for the shadow run, mirroring the golden set's quote_lyric fixtures.
     */
    private SongLyricLookup shadowLyricLookup() {
        Map<String, List<SongLyricEntry>> index = new LinkedHashMap<>();
        Object[][] titles = {
                {"Born in the USA", "Bruce Springsteen"}, {"Walking on sunshine", "Katrina and the Waves"},
                {"Girls just want to have fun", "Cyndi Lauper"}, {"Eye of the tiger", "Survivor"},
                {"Take on me", "a-ha"}, {"Do not worry be happy", "Bobby McFerrin"},
                {"Every breath you take", "The Police"}, {"Livin on a prayer", "Bon Jovi"},
                {"Sweet child o mine", "Guns N' Roses"}, {"I wanna dance with somebody", "Whitney Houston"},
                {"Careless whisper", "George Michael"}, {"Rolling in the deep", "Adele"},
                {"Thriller night", "Michael Jackson"}, {"What a wonderful world", "Louis Armstrong"},
                {"Hello is it me you are looking for", "Lionel Richie"}, {"Oops I did it again", "Britney Spears"},
                {"Stairway to heaven", "Led Zeppelin"}, {"Smells like teen spirit", "Nirvana"},
        };
        for (Object[] title : titles) {
            addLyric(index, (String) title[0], (String) title[1], SongLyricEntry.Kind.TITLE, (String) title[0]);
        }
        Object[][] lines = {
                {"Shape of You", "Ed Sheeran", "Shape of you, I am in love with the shape of you"},
                {"Bohemian Rhapsody", "Queen", "Bohemian rhapsody, is this the real life"},
                {"Bohemian Rhapsody", "Queen", "Mama, just killed a man"},
                {"Here Comes the Sun", "The Beatles", "Here comes the sun, doo-doo-doo-doo"},
                {"Let It Be", "The Beatles", "Let it be, let it be"},
                {"Dancing Queen", "ABBA", "Dancing queen, young and sweet"},
                {"We Will Rock You", "Queen", "We will, we will rock you"},
                {"Imagine", "John Lennon", "Imagine all the people living life in peace"},
                {"Wonderwall", "Oasis", "Wonderwall, you are my wonderwall"},
                {"Yesterday", "The Beatles", "Yesterday, all my troubles seemed so far away"},
                {"Don't Stop Believin'", "Journey", "Do not stop believin, hold on to that feelin"},
                {"I Will Survive", "Gloria Gaynor", "I will survive, hey hey"},
                {"Purple Rain", "Prince", "Purple rain, purple rain"},
                {"Hotel California", "Eagles", "Hotel California, such a lovely place"},
                {"Billie Jean", "Michael Jackson", "Billie Jean is not my lover"},
                {"Sweet Caroline", "Neil Diamond", "Sweet Caroline, good times never seemed so good"},
                {"Hey Jude", "The Beatles", "Hey Jude, do not make it bad"},
                {"We Are the Champions", "Queen", "We are the champions, my friends"},
        };
        for (Object[] line : lines) {
            addLyric(index, (String) line[0], (String) line[1], SongLyricEntry.Kind.LYRIC_LINE, (String) line[2]);
        }
        return forms -> {
            Map<String, List<SongLyricEntry>> found = new LinkedHashMap<>();
            if (forms == null) {
                return found;
            }
            for (String form : forms) {
                List<SongLyricEntry> hits = index.get(form);
                if (hits != null) {
                    found.put(form, hits);
                }
            }
            return found;
        };
    }

    private void addLyric(Map<String, List<SongLyricEntry>> index, String song, String artist,
                          SongLyricEntry.Kind kind, String phrase) {
        String normalized = normalizer.normalizeMark(phrase);
        index.computeIfAbsent(normalized, ignored -> new ArrayList<>()).add(new SongLyricEntry(song, artist, kind));
    }

    /** The shadow fixture feeds its synthetic register through the same lookup port as V87. */
    private FamousEntityLookup shadowFamousLookup(Set<String> normalizedMarks) {
        Map<String, List<FamousEntity>> entities = new LinkedHashMap<>();
        int[] entityId = {1};
        for (String normalized : normalizedMarks) {
            addShadowEntity(entities, "QTEST-" + entityId[0]++, normalized, FamousEntity.Kind.BRAND);
        }
        addShadowEntity(entities, "QTEST-SAMSUNG", "Samsung", FamousEntity.Kind.BRAND, "Galaxy S24 Ultra");
        addShadowEntity(entities, "QTEST-COCA", "Coca-Cola", FamousEntity.Kind.BRAND, "Cocca-Cola");
        addShadowEntity(entities, "QTEST-ADIDAS", "Adidas", FamousEntity.Kind.BRAND,
                "Three Stripes", "A D I D A S");
        addShadowEntity(entities, "QTEST-DRAGON-BALL", "Dragon Ball", FamousEntity.Kind.FRANCHISE,
                "Super Saiyan");
        addShadowEntity(entities, "QTEST-LIVERPOOL", "Liverpool FC", FamousEntity.Kind.SPORTS_TEAM,
                "Youll Never Walk Alone");
        addShadowEntity(entities, "QTEST-OHIO", "Ohio State Buckeyes", FamousEntity.Kind.SPORTS_TEAM,
                "Ohio State Football");
        addShadowEntity(entities, "QTEST-FLORIDA", "Florida Gators", FamousEntity.Kind.SPORTS_TEAM,
                "Go Gators");
        addShadowEntity(entities, "QTEST-ALABAMA", "Alabama Crimson Tide", FamousEntity.Kind.SPORTS_TEAM,
                "Bama Football");
        addShadowEntity(entities, "QTEST-USC", "USC Trojans", FamousEntity.Kind.SPORTS_TEAM, "Fight On");
        addShadowEntity(entities, "QTEST-HARRY", "Harry Potter", FamousEntity.Kind.FRANCHISE,
                "Expecto Patronum");
        addShadowEntity(entities, "QTEST-BEATLES", "The Beatles", FamousEntity.Kind.BRAND,
                "Hey Jude, do not make it bad");
        addShadowEntity(entities, "QTEST-IPHONE", "iPhone", FamousEntity.Kind.BRAND,
                "Official iPhone 15", "iphone 15 case");
        addShadowEntity(entities, "QTEST-STANLEY", "Stanley", FamousEntity.Kind.BRAND, "stanley tumbler");
        addShadowEntity(entities, "QTEST-PRINCE", "Prince", FamousEntity.Kind.CELEBRITY);
        addShadowEntity(entities, "QTEST-MJ", "Michael Jordan", FamousEntity.Kind.CELEBRITY);
        addShadowEntity(entities, "QTEST-ZENDAYA", "Zendaya", FamousEntity.Kind.CELEBRITY);
        for (String celebrity : List.of("Kanye West", "Taylor Swift", "Ed Sheeran", "Muhammad Ali",
                "Billie Eilish", "Elvis Presley", "Adele", "Ariana Grande", "Tiger Woods", "Oprah Winfrey",
                "Cristiano Ronaldo", "Beyoncé", "Kobe Bryant", "Tom Brady", "Selena Gomez", "Dwayne Johnson",
                "Lionel Messi", "Drake", "Elon Musk", "Justin Bieber", "Keanu Reeves", "LeBron James",
                "Marilyn Monroe", "Michael Jackson", "Serena Williams", "Simone Biles", "Stephen Curry")) {
            addShadowEntity(entities, "QTEST-PERSON-" + entityId[0]++, celebrity, FamousEntity.Kind.CELEBRITY);
        }
        return forms -> {
            Map<String, List<FamousEntity>> found = new LinkedHashMap<>();
            if (forms == null) {
                return found;
            }
            for (String form : forms) {
                List<FamousEntity> hits = entities.get(form);
                if (hits != null) {
                    found.put(form, hits);
                }
            }
            return found;
        };
    }

    private void addShadowEntity(Map<String, List<FamousEntity>> index, String id, String label,
                                 FamousEntity.Kind kind, String... aliases) {
        List<String> aliasList = List.of(aliases);
        List<String> normalizedAliases = aliasList.stream().map(normalizer::normalizeMark).toList();
        String normalizedLabel = normalizer.normalizeMark(label);
        FamousEntity entity = new FamousEntity(id, label, normalizedLabel, aliasList, normalizedAliases,
                kind, "V87-test");
        index.computeIfAbsent(normalizedLabel, ignored -> new ArrayList<>()).add(entity);
        for (String alias : normalizedAliases) {
            index.computeIfAbsent(alias, ignored -> new ArrayList<>()).add(entity);
        }
    }

    private List<Step5Finding> scoreListing(Step5Scorer scorer, Listing listing) {
        String productType = productTypeFor(listing);
        List<Step5Finding> findings = new ArrayList<>();
        addFindings(findings, scorer.score(listing.title(), productType));
        listing.bullets().forEach(bullet -> addFindings(findings, scorer.score(bullet, productType)));
        addFindings(findings, scorer.score(listing.description(), productType));
        addFindings(findings, scorer.score(listing.searchTerms(), productType));
        addFindings(findings, scorer.score(listing.brand(), productType));
        addFindings(findings, scorer.score(listing.imageText(), productType));
        return findings;
    }

    private static void addFindings(List<Step5Finding> target, List<Step5Finding> additions) {
        target.addAll(additions);
    }

    private String productTypeFor(Listing listing) {
        String text = java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(listing.title(), listing.description(), listing.searchTerms()),
                        listing.bullets().stream())
                .collect(Collectors.joining(" ")).toLowerCase(Locale.ROOT);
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

    private TrademarkScanner brandRegister() {
        return register("brand", brandMarks());
    }

    private List<String> brandMarks() {
        return TestRulesets.text(REFERENCE_REGISTER).lines()
                .map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
    }

    /**
     * Marks of the reference register that stand for famous brands, franchises/characters/bands and
     * sports teams (the categories R3 covers). Ordinary-word traps and the slogan stay non-famous unless
     * they are in the curated famous single-token list; marking those famous would erase the generic
     * word trap evaluation. The register's section comments are the only classification available in
     * the synthetic fixture.
     */
    private Set<String> famousReferenceMarks() {
        Set<String> famous = new LinkedHashSet<>();
        boolean famousSection = false;
        for (String raw : TestRulesets.text(REFERENCE_REGISTER).lines().toList()) {
            String line = raw.strip();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#")) {
                famousSection = line.startsWith("# Brands")
                        || line.startsWith("# Franchises")
                        || line.startsWith("# Professional teams")
                        || line.startsWith("# College teams");
                continue;
            }
            if (famousSection) {
                famous.add(normalizer.normalizeMark(line));
            }
        }
        return famous;
    }

    private TrademarkScanner register(String version, List<String> displayMarks) {
        Map<String, CatalogMark> marks = new LinkedHashMap<>();
        displayMarks.forEach(display -> {
            String normalized = normalizer.normalizeMark(display);
            marks.putIfAbsent(normalized, new CatalogMark(normalized, display));
        });
        return new TrademarkScanner(ruleset, new InMemoryTrademarkCatalog(version, new LinkedHashSet<>(marks.values())));
    }

    private void writeGoldenReport(double oldRecall, double oldFpRate,
                                   double productionRecall, double productionFpRate,
                                   double fixtureRecall, double fixtureFpRate,
                                   FamousEntitySnapshot productionSnapshot) throws IOException {
        Path out = Path.of("target/golden-report.json");
        StringBuilder report = new StringBuilder("{\n");
        report.append("  \"headline\": \"production-equivalent\",\n");
        report.append(String.format(Locale.ROOT, "  \"oldRecall_CanSuaNgay\": %.1f,\n", oldRecall));
        report.append(String.format(Locale.ROOT, "  \"oldFpRate_On\": %.1f,\n", oldFpRate));
        report.append(String.format(Locale.ROOT, "  \"productionEquivalentNewRecall_CanSuaNgay\": %.1f,\n",
                productionRecall));
        report.append(String.format(Locale.ROOT, "  \"productionEquivalentNewFpRate_On\": %.1f,\n",
                productionFpRate));
        report.append(String.format(Locale.ROOT, "  \"fixtureNewRecall_CanSuaNgay\": %.1f,\n", fixtureRecall));
        report.append(String.format(Locale.ROOT, "  \"fixtureNewFpRate_On\": %.1f,\n", fixtureFpRate));
        report.append(String.format(Locale.ROOT, "  \"famousEntitySnapshotVersion\": \"%s\",\n",
                productionSnapshot.version()));
        report.append(String.format(Locale.ROOT, "  \"famousEntitySnapshotEntities\": %d,\n",
                productionSnapshot.entityCount()));
        report.append(String.format(Locale.ROOT, "  \"famousEntitySnapshotSha256\": \"%s\"\n",
                productionSnapshot.sha256()));
        report.append("}\n");
        Files.writeString(out, report.toString(), StandardCharsets.UTF_8);
    }
}
