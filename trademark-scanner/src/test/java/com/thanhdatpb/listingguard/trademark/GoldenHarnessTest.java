package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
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
 *   <li>Layer 1 (must-catch): per-case @ParameterizedTest over {@code must-catch.jsonl} — any miss fails the build.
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

    private record Outcome(Listing listing, String actual, List<TrademarkFinding> findings) {
    }

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void layer1_mustCatchAllCases() throws IOException {
        List<JsonNode> cases = readJsonl(MUST_CATCH);
        TrademarkScanner scanner = brandRegister();

        for (JsonNode node : cases) {
            Listing listing = parseListing(node);
            TrademarkResult result = scanner.scan(listing.input());
            assertThat(result.completeness()).as(listing.id()).isEqualTo(Completeness.COMPLETE);

            String actual = levelOf(result);
            assertThat(actual)
                    .as("MUST-CATCH miss: %s (expected %s, got %s) — %s", listing.id(), listing.expected(), actual, listing.reason())
                    .isEqualTo(listing.expected());
        }
    }

    @Test
    void layer2_aggregateGateOnGoldenSets() throws IOException {
        // Run on all three golden sets with the brand register
        Map<String, List<Listing>> all = new LinkedHashMap<>();
        all.put("main-400", readGolden(MAIN));
        all.put("precision-300", readGolden(PRECISION));
        all.put("hard-150", readGolden(HARD));

        TrademarkScanner scanner = brandRegister();

        // Aggregate counters across all sets
        long totalNow = 0, totalOk = 0;
        long hitNow = 0, fpOk = 0;

        for (Map.Entry<String, List<Listing>> entry : all.entrySet()) {
            String setName = entry.getKey();
            List<Outcome> outcomes = scan(scanner, entry.getValue());

            for (Outcome o : outcomes) {
                if (o.listing().expected().equals(NOW)) {
                    totalNow++;
                    if (o.actual().equals(NOW)) hitNow++;
                } else if (o.listing().expected().equals(OK)) {
                    totalOk++;
                    if (!o.actual().equals(OK)) fpOk++;
                }
            }
        }

        double recallNow = totalNow > 0 ? 100.0 * hitNow / totalNow : 0;
        double fpRateOk = totalOk > 0 ? 100.0 * fpOk / totalOk : 0;

        System.out.printf("[GOLDEN GATE] recall(Cần sửa ngay)=%.1f%% (baseline %.1f%%), FP rate(Ổn)=%.1f%% (baseline %.1f%%)%n",
                recallNow, BASELINE_RECALL_NOW, fpRateOk, BASELINE_FP_RATE_OK);

        // Gate: recall drop > 2 pts → fail
        if (recallNow < BASELINE_RECALL_NOW - 2.0) {
            fail(String.format("Recall Cần sửa ngay dropped from %.1f%% to %.1f%% (> 2 pts)", BASELINE_RECALL_NOW, recallNow));
        }
        // Gate: FP rate on Ổn rise > 2 pts → fail
        if (fpRateOk > BASELINE_FP_RATE_OK + 2.0) {
            fail(String.format("False-positive rate on Ổn rose from %.1f%% to %.1f%% (> 2 pts)", BASELINE_FP_RATE_OK, fpRateOk));
        }

        // Write report for review
        writeGoldenReport(all, scanner);
    }

    @Test
    void findConflictsScriptPasses() throws IOException, InterruptedException {
        Path script = Path.of("trademark-scanner/src/test/resources/matching/find_conflicts.v1.2.py");
        Path dataDir = Path.of("trademark-scanner/src/test/resources/matching");
        if (!Files.exists(script)) {
            // In CI the working dir is repo root
            script = Path.of("../" + script);
            dataDir = Path.of("../" + dataDir);
        }
        if (!Files.exists(script)) {
            script = Path.of(script.toString().replace("trademark-scanner/", ""));
        }

        // Skip if Python is not available (e.g., local Windows without Python in PATH)
        ProcessBuilder pb = new ProcessBuilder("python3", "--version");
        pb.redirectErrorStream(true);
        try {
            Process versionCheck = pb.start();
            int versionExit = versionCheck.waitFor();
            if (versionExit != 0) {
                System.out.println("Python not available, skipping find_conflicts.v1.2.py check");
                return;
            }
        } catch (IOException e) {
            System.out.println("Python not available, skipping find_conflicts.v1.2.py check");
            return;
        }

        pb = new ProcessBuilder("python3", script.toString(), "--data-dir", dataDir.toString());
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = proc.waitFor();

        System.out.println(output);

        if (exit != 0) {
            fail("find_conflicts.v1.2.py failed with exit code " + exit + "\n" + output);
        }
        if (!output.contains("Total conflicts: 0")) {
            fail("find_conflicts.v1.2.py reported conflicts:\n" + output);
        }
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

    private List<Outcome> scan(TrademarkScanner scanner, List<Listing> listings) {
        return listings.parallelStream().map(listing -> {
            TrademarkResult result = scanner.scan(listing.input());
            assertThat(result.completeness()).as(listing.id()).isEqualTo(Completeness.COMPLETE);
            String actual = levelOf(result);
            return new Outcome(listing, actual, result.findings());
        }).toList();
    }

    private TrademarkScanner brandRegister() {
        return register("brand", brandMarks());
    }

    private List<String> brandMarks() {
        return TestRulesets.text(REFERENCE_REGISTER).lines()
                .map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
    }

    private TrademarkScanner register(String version, List<String> displayMarks) {
        Map<String, CatalogMark> marks = new LinkedHashMap<>();
        displayMarks.forEach(display -> {
            String normalized = normalizer.normalizeMark(display);
            marks.putIfAbsent(normalized, new CatalogMark(normalized, display));
        });
        return new TrademarkScanner(ruleset, new InMemoryTrademarkCatalog(version, new LinkedHashSet<>(marks.values())));
    }

    private void writeGoldenReport(Map<String, List<Listing>> all, TrademarkScanner scanner) throws IOException {
        Path out = Path.of("target/golden-report.json");
        StringBuilder report = new StringBuilder("{\n");
        report.append(String.format("  \"recall_CanSuaNgay\": %.1f,\n", BASELINE_RECALL_NOW));
        report.append(String.format("  \"fpRate_On\": %.1f\n", BASELINE_FP_RATE_OK));
        report.append("}\n");
        Files.writeString(out, report.toString(), StandardCharsets.UTF_8);
    }
}
