package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import com.thanhdatpb.listingguard.trademark.rules.ScanContext;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class TrademarkCoverageResearchTest {

    private static final String FIXTURE = "matching/tm-opt01a-catalog.v1.json";
    private static final String REGISTER = "eval/synthetic/reference-register.txt";
    private static final List<String> DATASETS = List.of("amazon-us-pod-400.v4.jsonl", "amazon-us-pod-300-precision.v4.jsonl",
            "amazon-us-pod-hard-150.v1.1.jsonl", "must-catch.jsonl", "heldout-2026-12.v1.jsonl", "heldout-2027-01.v2.jsonl");
    private final TrademarkRuleset ruleset = TestRulesets.shipped();
    private final TextNormalizer normalizer = new TextNormalizer(ruleset.normalization());
    private final ObjectMapper json = new ObjectMapper();

    record InputEvidence(String dataset, String id, Map<String, List<String>> normalizedInput,
                         String annotatedMarkKey, CatalogMark record, String normalizedAnnotatedField,
                         ScanEvidence providedPrinted) {}

    record ScanEvidence(RiskLevel risk, Completeness completeness, List<TrademarkFinding> findings) {
        static ScanEvidence from(TrademarkResult result) {
            return new ScanEvidence(result.riskLevel(), result.completeness(), result.findings());
        }
    }

    @Test
    void syntheticCatalogCoverageAndMatchingControls() throws Exception {
        String source = canonical(FIXTURE);
        JsonNode manifest = json.readTree(source);
        assertThat(manifest.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(sha256(source)).isEqualTo(TestRulesets.text(FIXTURE + ".sha256").strip());
        List<CatalogMark> records = new ArrayList<>();
        for (JsonNode row : manifest.path("records")) {
            String mark = row.path("mark").asText();
            String serial = row.path("serial").asText();
            var classes = new ArrayList<Integer>();
            row.path("niceClasses").forEach(number -> classes.add(number.asInt()));
            assertThat(serial).matches("TMOPT01A-[0-9]{3}");
            assertThat(classes).isNotEmpty().doesNotHaveDuplicates().allMatch(number -> number >= 1 && number <= 45);
            records.add(new CatalogMark(normalizer.normalizeMark(mark), mark, classes,
                    MarkStatus.valueOf(row.path("status").asText()), false, List.of(serial)));
        }
        assertThat(records).extracting(mark -> mark.sourceIds().getFirst()).doesNotHaveDuplicates();
        String version = manifest.path("id").asText();
        var empty = new InMemoryTrademarkCatalog(version + "-empty", List.of());
        var full = new InMemoryTrademarkCatalog(version, records);
        var before = new TrademarkScanner(ruleset, empty);
        var after = new TrademarkScanner(ruleset, full);
        Map<String, ScanEvidence> output = new TreeMap<>();
        for (String text : List.of("Velqorin", "Zevra Nulvek Sorqam", "Talven Qorvi Jexul Brena", "Keldavoo", "Plain pottery")) {
            output.put("absent/" + text, scan(before, text));
            output.put("covered/" + text, scan(after, text));
        }
        assertThat(output.entrySet()).filteredOn(entry -> entry.getKey().startsWith("absent/"))
                .allSatisfy(entry -> assertThat(entry.getValue().risk()).isEqualTo(RiskLevel.LOW));
        assertThat(output.get("covered/Velqorin").risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(output.get("covered/Zevra Nulvek Sorqam").risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(output.get("covered/Plain pottery").risk()).isEqualTo(RiskLevel.LOW);

        // The default recipe limits exact windows to three tokens. A direct catalog lookup proves the mark is present.
        assertThat(full.findExact(List.of("talven qorvi jexul brena"))).hasSize(1);
        assertThat(ruleset.matching().maxExactTokens()).isEqualTo(3);
        assertThat(output.get("covered/Talven Qorvi Jexul Brena").findings()).isEmpty();
        var fuzzy = output.get("covered/Keldavoo");
        assertThat(fuzzy.risk()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(fuzzy.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.ruleId()).isEqualTo("catalog_fuzzy");
            assertThat(finding.evidence().matchedMark()).isEqualTo("Keldavo");
        });
        assertThat(output.values()).allSatisfy(row -> assertThat(row.completeness()).isEqualTo(Completeness.COMPLETE));

        // Change the exact budget while leaving fuzzy retrieval at three tokens.
        String yaml = canonical(TestRulesets.SHIPPED).replace("  max_ngram_tokens: 3\n",
                "  max_ngram_tokens: 3\n  max_exact_tokens: 4\n");
        TrademarkRuleset fourToken = TrademarkRulesetLoader.parse(yaml);
        assertThat(fourToken.matching().maxExactTokens()).isEqualTo(4);
        assertThat(fourToken.matching().maxNgramTokens()).isEqualTo(ruleset.matching().maxNgramTokens());
        var wider = new TrademarkScanner(fourToken, full);
        var widerPhrase = scan(wider, "Talven Qorvi Jexul Brena");
        assertThat(widerPhrase.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(widerPhrase.findings()).singleElement().satisfies(finding ->
                assertThat(finding.ruleId()).isEqualTo("catalog_phrase"));
        assertThat(scan(wider, "Talven Qorvi Jexul").risk()).isEqualTo(RiskLevel.LOW);
        assertThat(scan(wider, "Plain pottery")).isEqualTo(output.get("covered/Plain pottery"));
        assertThat(scan(wider, "Keldavoo")).isEqualTo(fuzzy);

        write("tm-opt01a-catalog-controls.json", Map.of("catalog", version, "sha256", sha256(source), "probes", output,
                "exactWindowCounterfactual", Map.of("beforeRulesetSha256", ruleset.contentHash(),
                        "afterRulesetSha256", fourToken.contentHash(), "before", output.get("covered/Talven Qorvi Jexul Brena"),
                        "after", widerPhrase)));
    }

    @Test
    void historicalInputAndCatalogEvidence() throws Exception {
        String source = canonical(REGISTER);
        Map<String, CatalogMark> keys = new LinkedHashMap<>();
        source.lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .forEach(mark -> keys.putIfAbsent(normalizer.normalizeMark(mark), new CatalogMark(normalizer.normalizeMark(mark), mark)));
        assertThat(keys).hasSize(102);
        var catalog = new InMemoryTrademarkCatalog("synthetic-reference-v1", keys.values());
        var scanner = new TrademarkScanner(ruleset, catalog);
        var observations = new ArrayList<InputEvidence>();
        Map<String, String> datasetHashes = new TreeMap<>();
        for (String dataset : DATASETS) {
            String text = canonical("matching/" + dataset);
            datasetHashes.put(dataset, sha256(text));
            for (String line : text.lines().filter(row -> !row.isBlank()).toList()) {
                observations.add(evidence(dataset, json.readTree(line), scanner, catalog));
            }
        }
        write("tm-opt01a-inputs.json", Map.of("catalogId", catalog.version(), "catalogSha256", sha256(source),
                "datasetSha256", datasetHashes, "rulesetSha256", ruleset.contentHash(), "register", keys,
                "algorithms", AlgorithmVersions.CURRENT, "scanFields", ruleset.matching().scanFields(),
                "scorerActive", scanner.scorerActive(), "matching", ruleset.matching(),
                "observations", observations));
    }

    private InputEvidence evidence(String dataset, JsonNode row, TrademarkScanner scanner, InMemoryTrademarkCatalog catalog) {
        List<String> bullets = new ArrayList<>();
        row.path("bullets").forEach(bullet -> bullets.add(bullet.asText()));
        var input = new TrademarkCheckInput(row.path("title").asText(), List.of(), bullets, row.path("description").asText(),
                row.path("brand").asText(), null, row.path("search_terms").asText(), null);
        var context = ScanContext.create(ruleset, catalog, normalizer, CanonicalInput.of(input));
        Map<String, List<String>> fields = new LinkedHashMap<>();
        context.fields().forEach(field -> fields.put(field.name(), field.tokens().stream().map(Token::text).toList()));
        String annotation = row.path("mark_text").asText("");
        String mark = normalizer.normalizeMark(annotation);
        String location = row.path("location").asText("");
        String printed = row.path("image_text").asText("");
        ScanEvidence printedResult = printed.isBlank() ? null
                : ScanEvidence.from(scanner.scanPrinted(TrademarkCheckInput.ofTitle(printed), Watchlist.EMPTY));
        return new InputEvidence(dataset, row.path("id").asText(), fields, mark, catalog.findExact(List.of(mark)).get(mark),
                normalizer.normalizeMark(row.path(location).asText("")), printedResult);
    }

    private static ScanEvidence scan(TrademarkScanner scanner, String text) {
        return ScanEvidence.from(scanner.scan(TrademarkCheckInput.ofTitle(text)));
    }

    private static String canonical(String path) {
        return TestRulesets.text(path).replace("\r\n", "\n");
    }

    private static String sha256(String text) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private void write(String name, Object data) throws IOException {
        json.writerWithDefaultPrettyPrinter().writeValue(Path.of("target", name).toFile(), data);
    }
}
