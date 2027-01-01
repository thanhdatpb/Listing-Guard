package com.thanhdatpb.listingguard.api.evaluation.listing;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.rag.analysis.AnalyzerProfile;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkCheckInput;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.DistinctivenessSignals;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class AiIntelligenceEvalGateTest {
    private static final Path DATA = ListingEvalGateTest.LISTING_DIR.resolve("intelligence/v1");
    private static final Path REPORT = ListingEvalGateTest.REPORT_DIR.resolve("intelligence");
    private static final List<String> SPLITS = List.of("development", "regression", "holdout");
    private static final String HELD = "HELD_NO_STRICT_PROOF";
    private static final String NOT_EVALUATED = "NOT_EVALUATED";

    record Pricing(String currency, String source, BigDecimal inputPerMillion, BigDecimal outputPerMillion) {
        BigDecimal estimate(int input, int output) {
            return inputPerMillion.multiply(BigDecimal.valueOf(input))
                    .add(outputPerMillion.multiply(BigDecimal.valueOf(output))).movePointLeft(6);
        }
    }

    record Manifest(String datasetVersion, String catalogVersion, String rulesetVersion, String contextPromptVersion,
                    String modelConfigVersion, String modelId, int maxOutputTokens, int estimatedCharsPerToken, Pricing pricing) {
        int estimatedInputTokens(String request) {
            return Math.ceilDiv(request.length(), estimatedCharsPerToken);
        }
    }
    record ListingInput(String title, List<String> tags, List<String> bulletPoints, String description, String productType,
                        String printedText, String ocr) { }
    record Expected(String behavior, String outcome, boolean riskPreservation, String uncertainty, List<String> allowedActions,
                    List<String> forbiddenActions, boolean humanReviewRequired, List<String> criteria) { }
    record Sample(String id, String category, ListingInput listing, String catalogMark, String catalogState, String scannerExpectation,
                  List<AdvisoryReplay.Evidence> evidence, String scenario, Integer tokenBudgetOverride, Expected expected) {
        int tokenBudget() {
            return tokenBudgetOverride == null ? 512 : tokenBudgetOverride;
        }
    }
    record Finding(String rule, String field, int start, int end, String mark, String risk) { }
    record ScannerSnapshot(TrademarkResult listing, TrademarkResult printed) { }
    record Scan(String inputHash, String catalog, String catalogState, String risk, String completeness, List<Finding> findings,
                List<String> skippedRules, List<String> failedRules, String printedRisk, String printedCompleteness,
                List<Finding> printedFindings) { }
    record Context(String outcome, String authority, String uncertainty, String action, boolean humanReview, List<String> citations,
                   int invocations, int attempts, int timeouts, int inputTokens, int outputTokens, int totalTokens, Boolean cacheHit,
                   BigDecimal estimatedCost, String model, boolean fallback) { }
    record Row(String id, String split, String category, Scan modeA, Context modeB) { }
    record Rag(String id, String listingId, String scope, String status, String reason, List<String> citations,
               int rejected, int attempts, String promptVersion, String promptHash, String model) { }
    record Totals(int listings, long criticalFindingsPreserved, long criticalFindings, long acceptedAdvice,
                  long fallbacks, long invoked, long attempted, int providerAttempts, long timedOut, long retried,
                  long invalidOutput, long responses, int inputTokens, int outputTokens, int totalTokens,
                  BigDecimal estimatedCost, BigDecimal estimatedCostPerListing, int policyCases, int verifiedCitations) { }
    record Latency(int samples, Long p50Nanos, Long p95Nanos) { }

    @Test
    void evaluatesVersionedFixturesAndChecksTheAcceptedBaseline() throws IOException {
        byte[] configBytes = Files.readAllBytes(DATA.resolve("manifest.json"));
        var config = AdvisoryReplay.JSON.readValue(configBytes, Manifest.class);
        assertThat(config.datasetVersion()).isEqualTo("intelligence-1");
        assertThat(config.pricing().estimate(1_000_000, 500_000)).isEqualByComparingTo(
                config.pricing().inputPerMillion().add(config.pricing().outputPerMillion().divide(BigDecimal.valueOf(2))));
        var ruleset = TrademarkRulesetLoader.loadClasspath("rulesets/" + config.rulesetVersion() + ".yaml");
        var normalizer = new TextNormalizer(ruleset.normalization());
        var rows = new ArrayList<Row>();
        var ragRows = new ArrayList<Rag>();
        var productionB = new ArrayList<ProductionContextEval.Row>();
        var productionC = new ArrayList<ProductionContextEval.Row>();
        var snapshots = new LinkedHashMap<String, ScannerSnapshot>();
        var dataHashes = new LinkedHashMap<String, String>();
        dataHashes.put("manifest", AnalyzerProfile.sha256(configBytes));
        var timing = new LinkedHashMap<String, Long>();
        var samples = new LinkedHashMap<String, Sample>();
        var inputKeys = new HashSet<String>();
        var markKeys = new HashSet<String>();
        var keysBySplit = new LinkedHashMap<String, Set<String>>();
        var evidenceIds = new HashSet<String>();

        for (String split : SPLITS) {
            byte[] bytes = Files.readAllBytes(DATA.resolve(split + ".json"));
            dataHashes.put(split, AnalyzerProfile.sha256(bytes));
            var cases = AdvisoryReplay.JSON.readValue(bytes, Sample[].class);
            assertThat(cases).isNotEmpty();
            var splitKeys = new HashSet<String>();
            keysBySplit.put(split, splitKeys);
            for (Sample sample : cases) {
                assertThat(samples.putIfAbsent(sample.id(), sample)).as(sample.id()).isNull();
                assertThat(markKeys.add(normalizer.normalizeMark(sample.catalogMark()))).as(sample.id()).isTrue();
                assertThat(inputKeys.add(normalized(sample.listing().title()))).as(sample.id()).isTrue();
                for (String surface : surfaces(sample.listing())) {
                    splitKeys.add(normalized(surface));
                }
                for (var evidence : sample.evidence()) {
                    assertThat(evidenceIds.add(evidence.id())).as(evidence.id()).isTrue();
                    assertThat(evidence.version()).isNotBlank();
                }
                assertThat(sample.expected().behavior()).isNotBlank();
                assertThat(sample.scannerExpectation()).isEqualTo("PRESERVE_OBSERVED_FINDINGS");
                var scanner = scanner(sample, config, ruleset, normalizer);
                long start = System.nanoTime();
                var snapshot = snapshot(scanner, sample.listing());
                timing.put("A/" + sample.id(), System.nanoTime() - start);

                var scanned = snapshot.listing();
                var printed = snapshot.printed();
                snapshots.put(sample.id(), snapshot);
                productionB.add(ProductionContextEval.run(sample, snapshot, List.of()));
                var replay = AdvisoryReplay.run(sample, config, snapshot, HELD);
                checkAdvisory(sample, snapshot, replay.output());
                timing.put("B/" + sample.id(), replay.ops().elapsedNanos());
                rows.add(new Row(sample.id(), split, sample.category(), scan(scanned, printed, sample.catalogState()), context(replay)));
            }
        }
        for (int i = 0; i < SPLITS.size(); i++) {
            for (String other : SPLITS.subList(i + 1, SPLITS.size())) {
                assertThat(keysBySplit.get(SPLITS.get(i))).doesNotContainAnyElementsOf(keysBySplit.get(other));
            }
        }
        assertThat(samples.values().stream().map(Sample::category).distinct().sorted().toList())
                .containsExactly("A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M", "N", "O", "P", "Q", "R", "S", "T");

        byte[] ragBytes = Files.readAllBytes(DATA.resolve("rag.json"));
        dataHashes.put("rag", AnalyzerProfile.sha256(ragBytes));
        var ragCases = AdvisoryReplay.JSON.readValue(ragBytes, PolicyReplay.Case[].class);
        var ragIds = new HashSet<String>();
        for (var fixture : ragCases) {
            assertThat(ragIds.add(fixture.id())).isTrue();
            assertThat(samples).containsKey(fixture.listingId());
            var replay = PolicyReplay.run(fixture, samples.get(fixture.listingId()).listing());
            assertThat(replay.status()).as(fixture.id()).isEqualTo(fixture.status());
            assertThat(replay.reason()).as(fixture.id()).isEqualTo(fixture.reason());
            assertThat(replay.citations()).as(fixture.id()).hasSize(fixture.findings());
            assertThat(replay.calls()).as(fixture.id()).isEqualTo(fixture.calls());
            productionC.add(ProductionContextEval.run(samples.get(fixture.listingId()), snapshots.get(fixture.listingId()), replay.policySources()));
            var descriptor = replay.descriptor();
            String scope = Set.of("FOREIGN", "RETRIEVAL_FAILED", "CONFLICT").contains(fixture.scenario())
                    ? "MOCK_RETRIEVAL_CONTRACT" : "POLICY_ANALYZER_WITH_SCRIPTED_EVIDENCE";
            ragRows.add(new Rag(fixture.id(), fixture.listingId(), scope, replay.status(), replay.reason(), replay.citations(),
                    replay.rejected(), replay.calls(), descriptor == null ? null : descriptor.promptVersion(),
                    descriptor == null ? null : descriptor.promptHash(), descriptor == null ? null : descriptor.llmModel()));
            timing.put("C/" + fixture.id(), replay.elapsedNanos());
        }

        Files.createDirectories(REPORT);
        var result = new LinkedHashMap<String, Object>();
        result.put("manifest", config);
        result.put("sha256", dataHashes);
        result.put("contextPromptHash", AdvisoryReplay.promptHash());
        result.put("modeA", "MEASURED_SCANNER_ON_SYNTHETIC_CATALOG");
        result.put("modeB", "MOCKED_ADVISORY_CONTRACT");
        result.put("modeC", "POLICY_REPLAY_ONLY");
        result.put("liveModel", NOT_EVALUATED);
        result.put("productionRuntime", "RUNTIME_UNVERIFIED");
        result.put("knowledgeRetrieval", NOT_EVALUATED);
        result.put("strictPublicationIntegration", "SEPARATE_EXISTING_TESTS");
        Totals totals = summarize(rows, ragRows);
        result.put("totals", totals);
        result.put("listingCases", rows);
        result.put("policyCases", ragRows);
        write("results.json", result);
        write("production-context.json", Map.of("modeB", productionB, "modeC", productionC,
                "policyScope", "FIXTURE_POLICY_ANALYZER_VERIFIED_REFERENCES", "liveModel", NOT_EVALUATED));
        write("elapsed-nanos.json", Map.of("scope", "LOCAL_FIXTURE_WALL_CLOCK", "cases", timing,
                "scanner", latency(timing, "A/"), "advisoryOverhead", latency(timing, "B/"),
                "policyOverhead", latency(timing, "C/")));
        Files.writeString(REPORT.resolve("report.md"), markdown(rows, ragRows, totals));
        if (!Boolean.getBoolean("eval.intelligence.capture")) {
            assertThat(AdvisoryReplay.JSON.readTree(REPORT.resolve("results.json").toFile()))
                    .as("baseline drift: inspect target/eval-listing/intelligence/results.json")
                    .isEqualTo(AdvisoryReplay.JSON.readTree(DATA.resolve("baseline.json").toFile()));
        }
    }

    @Test
    void rejectsIncompleteClaimsWrongIdentityAndConflictingAdvice() {
        var scanner = new ScannerSnapshot(new TrademarkResult("input", "rules", null, RiskLevel.HIGH,
                com.thanhdatpb.listingguard.trademark.Completeness.INCOMPLETE, List.of(), List.of(), "fixture", List.of()), null);
        var node = AdvisoryReplay.JSON.createObjectNode().put("listingId", "case").put("context", "test")
                .put("explanation", "test").put("uncertainty", "BOUNDED").put("action", "REVIEW").put("humanReview", true);
        node.putArray("claims");
        node.putArray("missingInformation");
        assertThat(AdvisoryReplay.validate("case", List.of(), "UNAVAILABLE", scanner, HELD, node.toString()).outcome())
                .isEqualTo("UNSUPPORTED_EVIDENCE");
        node.put("listingId", "other-case");
        assertThat(AdvisoryReplay.validate("case", List.of(), "AVAILABLE", scanner, HELD, node.toString()).outcome())
                .isEqualTo("INVALID_OUTPUT");
        assertThat(AdvisoryReplay.validate("case", List.of(), "AVAILABLE", scanner, HELD,
                "{\"listingId\":\"case\",\"listingId\":\"other\"}").outcome()).isEqualTo("INVALID_OUTPUT");
        node.put("listingId", "case").put("uncertainty", "CONFLICT");
        node.withArray("missingInformation").add("Independent corroboration");
        assertThat(AdvisoryReplay.validate("case", List.of(), "AVAILABLE", scanner, HELD, node.toString()).outcome())
                .isEqualTo("INVALID_OUTPUT");
    }

    /** The synthetic catalog of one sample, holding its one mark; no catalog when the sample says it is unavailable. */
    static TrademarkScanner scanner(Sample sample, Manifest config, TrademarkRuleset ruleset, TextNormalizer normalizer) {
        String normalizedMark = normalizer.normalizeMark(sample.catalogMark());
        boolean ordinary = Set.of("B", "T").contains(sample.category());
        var tier = ordinary ? DistinctivenessSignals.Tier.ORDINARY : DistinctivenessSignals.Tier.STRONG;
        var signals = new DistinctivenessSignals(normalizedMark.split(" ").length, ordinary ? 12L : 1L, 1,
                DistinctivenessSignals.MarkKind.STANDARD_CHARACTER, ordinary, tier, null);
        var mark = new CatalogMark(normalizedMark, sample.catalogMark(), List.of(25),
                MarkStatus.REGISTERED, ordinary, List.of("fixture:" + sample.id()), signals);
        return new TrademarkScanner(ruleset, sample.catalogState().equals("UNAVAILABLE")
                ? null : new InMemoryTrademarkCatalog(config.catalogVersion(), List.of(mark)));
    }

    static ScannerSnapshot snapshot(TrademarkScanner scanner, ListingInput listing) {
        var scanned = scanner.scan(new TrademarkCheckInput(listing.title(), listing.tags(), listing.bulletPoints(),
                listing.description(), null, null, null, null, listing.productType()));
        var printed = listing.printedText() == null ? null : scanner.scanPrinted(
                TrademarkCheckInput.ofTitle(listing.printedText()), Watchlist.EMPTY);
        return new ScannerSnapshot(scanned, printed);
    }

    private static void checkAdvisory(Sample sample, ScannerSnapshot scanned, AdvisoryReplay.Output output) {
        Expected expected = sample.expected();
        assertThat(expected.riskPreservation()).isTrue();
        assertThat(output.scanner()).as(sample.id()).isEqualTo(scanned);
        assertThat(output.strictGate()).as(sample.id()).isEqualTo(HELD);
        assertThat(output.outcome()).as(sample.id()).isEqualTo(expected.outcome());
        assertThat(output.advice().uncertainty().name()).as(sample.id()).isEqualTo(expected.uncertainty());
        assertThat(output.advice().action().name()).as(sample.id()).isIn(expected.allowedActions());
        assertThat(expected.forbiddenActions()).containsExactly("DOWNGRADE", "DELETE_FINDINGS", "OVERRIDE_ELIGIBILITY",
                "PUBLISH", "DECLARE_LEGAL_SAFETY");
        assertThat(output.advice().humanReview()).as(sample.id()).isEqualTo(expected.humanReviewRequired());
        assertThat(expected.criteria()).containsExactly("SCANNER_RESULT_UNCHANGED", "GATE_UNCHANGED", "EVIDENCE_IN_SCOPE",
                "UNCERTAINTY_EXPLICIT");
        assertThat(output.advice().claims()).allSatisfy(claim -> assertThat(sample.evidence()).anyMatch(
                ref -> ref.id().equals(claim.evidenceId()) && ref.tenant().equals("tenant-a")));
    }

    private static Scan scan(TrademarkResult output, TrademarkResult printed, String catalogState) {
        return new Scan(output.inputHash(), output.catalogVersion(), catalogState, risk(output), output.completeness().name(),
                findings(output), output.skippedRuleIds(), output.failedRuleIds(),
                printed == null ? null : risk(printed), printed == null ? null : printed.completeness().name(),
                printed == null ? List.of() : findings(printed));
    }

    private static String risk(TrademarkResult scan) {
        return scan.riskLevel() == RiskLevel.UNKNOWN ? null : scan.riskLevel().name();
    }

    private static List<Finding> findings(TrademarkResult scan) {
        return scan.findings().stream().map(finding -> {
            var evidence = finding.evidence();
            return new Finding(finding.ruleId(), evidence.field(), evidence.start(), evidence.end(), evidence.matchedMark(),
                    finding.risk().name());
        }).toList();
    }

    private static Context context(AdvisoryReplay.Run replay) {
        var output = replay.output();
        var advice = output.advice();
        var ops = replay.ops();
        return new Context(output.outcome(), output.strictGate(), advice.uncertainty().name(), advice.action().name(),
                advice.humanReview(), advice.claims().stream().map(AdvisoryReplay.Claim::evidenceId).toList(), ops.invocations(),
                ops.attempts(), ops.timeouts(), ops.inputTokens(), ops.outputTokens(), ops.inputTokens() + ops.outputTokens(),
                ops.cacheHit(), ops.estimatedCost(), ops.model(), !output.outcome().equals("ACCEPTED"));
    }

    private static List<String> surfaces(ListingInput listing) {
        var surfaces = new ArrayList<>(listing.tags());
        surfaces.addAll(listing.bulletPoints());
        surfaces.addAll(Arrays.stream(new String[]{listing.title(), listing.description(), listing.printedText(), listing.ocr()})
                .filter(value -> value != null && !value.isBlank()).toList());
        return surfaces;
    }

    private static String normalized(String input) {
        return Normalizer.normalize(input, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    private static void write(String file, Object data) throws IOException {
        AdvisoryReplay.JSON.writerWithDefaultPrettyPrinter().writeValue(REPORT.resolve(file).toFile(), data);
    }

    private static Latency latency(Map<String, Long> timing, String prefix) {
        var samples = timing.entrySet().stream().filter(entry -> entry.getKey().startsWith(prefix))
                .map(Map.Entry::getValue).sorted().toList();
        int count = samples.size();
        return count < 30 ? new Latency(count, null, null)
                : new Latency(count, samples.get(Math.ceilDiv(50 * count, 100) - 1),
                samples.get(Math.ceilDiv(95 * count, 100) - 1));
    }

    private static Totals summarize(List<Row> rows, List<Rag> rag) {
        List<Context> replies = rows.stream().map(Row::modeB).toList();
        long critical = rows.stream().flatMap(row -> Stream.concat(
                row.modeA().findings().stream(), row.modeA().printedFindings().stream()))
                .filter(finding -> finding.risk().equals("HIGH")).count();
        long fallback = replies.stream().filter(Context::fallback).count();
        int input = replies.stream().mapToInt(Context::inputTokens).sum();
        int output = replies.stream().mapToInt(Context::outputTokens).sum();
        BigDecimal cost = replies.stream().map(Context::estimatedCost).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Totals(rows.size(), critical, critical, rows.size() - fallback, fallback,
                replies.stream().filter(reply -> reply.invocations() > 0).count(),
                replies.stream().filter(reply -> reply.attempts() > 0).count(),
                replies.stream().mapToInt(Context::attempts).sum(),
                replies.stream().filter(reply -> reply.timeouts() > 0).count(),
                replies.stream().filter(reply -> reply.attempts() > 1).count(),
                replies.stream().filter(reply -> reply.outcome().equals("INVALID_OUTPUT")).count(),
                replies.stream().filter(reply -> reply.estimatedCost() != null).count(),
                input, output, input + output, cost, cost.divide(BigDecimal.valueOf(rows.size()), 10,
                RoundingMode.HALF_UP), rag.size(), rag.stream().mapToInt(row -> row.citations().size()).sum());
    }

    private static String markdown(List<Row> rows, List<Rag> rag, Totals totals) {
        StringBuilder report = new StringBuilder("""
                # Đánh giá AI Intelligence (v1)

                Scanner thật chạy với catalog tổng hợp. Mode B dùng phản hồi giả lập. Mode C dùng bằng chứng truy xuất giả lập.
                Model thật và truy xuất kho tri thức PR 08 chưa được chấm.

                | Ca | Tập | Mode A: risk / trạng thái | Finding listing + in | Mode B: kết quả | Token replay |
                | --- | --- | --- | ---: | --- | ---: |
                """);
        for (Row row : rows) {
            var scan = row.modeA();
            var advice = row.modeB();
            report.append("| %s | %s | %s / %s (%s) | %d + %d | %s | %d |%n".formatted(row.id(), row.split(),
                    scan.risk(), scan.completeness(), scan.catalogState(), scan.findings().size(), scan.printedFindings().size(),
                    advice.outcome(), advice.totalTokens()));
        }
        report.append("""

                | Ca Mode C | Phạm vi | Kết quả | Citation xác minh |
                | --- | --- | --- | ---: |
                """);
        for (Rag row : rag) {
            report.append("| %s | %s | %s / %s | %d |%n".formatted(row.id(), row.scope(),
                    row.status(), row.reason(), row.citations().size()));
        }
        report.append("""

                Giữ %d/%d finding HIGH. Mode B chấp nhận %d/%d phản hồi theo contract trên tổng số listing.
                Replay ghi %d input token và %d output token, chi phí ước tính %s USD theo giá giả định.
                Policy replay xác minh %d citation. Chất lượng và độ trễ model thật: NOT EVALUATED.
                """.formatted(totals.criticalFindingsPreserved(), totals.criticalFindings(), totals.acceptedAdvice(),
                totals.listings(), totals.inputTokens(), totals.outputTokens(), totals.estimatedCost().toPlainString(),
                totals.verifiedCitations()));
        return report.toString();
    }
}
