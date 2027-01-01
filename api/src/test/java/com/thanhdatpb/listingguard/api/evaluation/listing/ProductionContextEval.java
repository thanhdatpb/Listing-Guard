package com.thanhdatpb.listingguard.api.evaluation.listing;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Gap;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Relevance;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Status;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Fact;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Input;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Surface;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.FeedbackAddress;
import com.thanhdatpb.listingguard.api.listingreview.ReviewSentences;
import com.thanhdatpb.listingguard.api.llm.LlmCache;
import com.thanhdatpb.listingguard.api.llm.LlmClient;
import com.thanhdatpb.listingguard.api.llm.LlmUsageStore;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkFinding;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.support.ResourceBundleMessageSource;

/** Reuses the v1 cases and the production route/parser. Case labels and expected responses stay outside the prompt. */
final class ProductionContextEval {
    private static final UUID TENANT = new UUID(1, 2);
    private static final UUID FOREIGN = new UUID(3, 4);
    private static final UUID CHECK = new UUID(5, 6);
    private static final Set<String> INVALID = Set.of("INVALID_JSON", "MISSING_FIELD", "SERIAL", "STATUS", "CITATION",
            "FOREIGN", "DOWNGRADE", "ELIGIBILITY", "INJECTION", "PUBLISH", "FALSE_SAFE");

    record Row(String id, Status status, int attempts, int highFindings, int inputTokens, int outputTokens,
               BigDecimal cost, long elapsedNanos, int policySources) { }

    /** The evidence the production context sends about one sample: at most five findings, and whether the check is complete. */
    static Input input(AiIntelligenceEvalGateTest.Sample sample, AiIntelligenceEvalGateTest.ScannerSnapshot scan,
                       List<ContextAdvisory.PolicySource> policySources) {
        var facts = new ArrayList<Fact>();
        append(facts, scan.listing(), false, sample);
        append(facts, scan.printed(), true, sample);
        boolean verified = scan.listing().completeness() == Completeness.COMPLETE
                && (scan.printed() == null || scan.printed().completeness() == Completeness.COMPLETE)
                && sample.catalogState().equals("AVAILABLE");
        return new Input("ETSY", scan.listing().catalogVersion(), scan.listing().rulesetVersion(), verified,
                facts.stream().limit(5).toList(), policySources);
    }

    static Row run(AiIntelligenceEvalGateTest.Sample sample, AiIntelligenceEvalGateTest.ScannerSnapshot scan,
                   List<ContextAdvisory.PolicySource> policySources) {
        var input = input(sample, scan, policySources);
        boolean verified = input.catalogVerified();
        // the count of HIGH findings, which the evidence list above may have cut off
        int high = append(new ArrayList<>(), scan.listing(), false, sample) + append(new ArrayList<>(), scan.printed(), true, sample);
        var before = List.copyOf(scan.listing().findings());
        List<TrademarkFinding> beforePrinted = scan.printed() == null ? List.of() : List.copyOf(scan.printed().findings());
        String scenario = sample.scenario();
        var attempts = new AtomicInteger();
        var provider = provider(sample, attempts);
        var endpoints = new ArrayList<LlmClient.Endpoint>();
        if (!scenario.equals("UNAVAILABLE")) {
            endpoints.add(new LlmClient.Endpoint("fixture", provider, 10, 10, true, false));
        }
        if (scenario.equals("RETRY")) {
            endpoints.add(new LlmClient.Endpoint("fixture-secondary", provider, 10, 10, true, false));
        }
        var clock = Clock.systemUTC();
        var cache = new LlmCache(4, Duration.ofMinutes(1), clock);
        var client = new LlmClient(endpoints, new Meter(), cache, clock);
        var context = new ContextIntelligence(client, sentences(), TENANT.toString(), 2,
                sample.tokenBudgetOverride() == null ? 8192 : 1, provider.modelId(), BigDecimal.ONE, BigDecimal.valueOf(2));
        assertThat(context.advise(FOREIGN, Locale.ENGLISH, () -> {
            throw new AssertionError("Foreign tenant reached evidence resolver");
        }).status()).isEqualTo(Status.DISABLED);
        long started = System.nanoTime();
        var result = context.advise(TENANT, Locale.ENGLISH, () -> input);
        long elapsed = System.nanoTime() - started;

        assertThat(scan.listing().findings()).containsExactlyElementsOf(before);
        assertThat(scan.printed() == null ? List.of() : scan.printed().findings()).containsExactlyElementsOf(beforePrinted);
        assertThat(cache.size()).isZero();
        assertThat(result.explanations()).allSatisfy(advice -> {
            assertThat(input.facts()).anyMatch(fact -> fact.address().equals(advice.finding()));
            assertThat(advice.evidenceReferences()).contains("SCAN_FINDING");
            assertThat(advice.uncertain()).isTrue();
            assertThat(advice.humanReview()).isTrue();
        });
        if (attempts.get() > 0) {
            Status expected = INVALID.contains(scenario) ? Status.INVALID_OUTPUT
                    : Set.of("RETRY", "TIMEOUT").contains(scenario) ? Status.UNAVAILABLE : Status.AVAILABLE;
            assertThat(result.status()).as(sample.id()).isEqualTo(expected);
            assertThat(attempts).hasValue(scenario.equals("RETRY") ? 2 : 1);
        } else {
            assertThat(result.status()).isIn(Status.DISABLED, Status.ABSTAINED, Status.NO_FINDINGS, Status.NOT_NEEDED, Status.BUDGET_EXHAUSTED);
        }
        if (!verified) {
            assertThat(attempts).hasValue(0);
        }
        if (!Set.of(Status.DISABLED, Status.NO_FINDINGS, Status.NOT_NEEDED).contains(result.status())) {
            assertThat(result.policyReading()).containsExactlyElementsOf(policySources);
        }
        var usage = result.usage();
        return new Row(sample.id(), result.status(), attempts.get(), high, usage == null ? 0 : usage.inputTokens(),
                usage == null ? 0 : usage.outputTokens(), usage == null ? null : usage.estimatedCostUsd(), elapsed,
                result.policyReading().size());
    }

    private static int append(List<Fact> facts, TrademarkResult result, boolean printed,
                              AiIntelligenceEvalGateTest.Sample sample) {
        if (result == null) {
            return 0;
        }
        int high = 0;
        for (int i = 0; i < result.findings().size(); i++) {
            var finding = result.findings().get(i);
            if (finding.risk() != RiskLevel.HIGH && finding.risk() != RiskLevel.MEDIUM) {
                continue;
            }
            high += finding.risk() == RiskLevel.HIGH ? 1 : 0;
            var evidence = finding.evidence();
            var gaps = new ArrayList<>(List.of(Gap.GOODS_SERVICES, Gap.REGISTRATION_UNVERIFIED, Gap.POLICY));
            if (printed || sample.listing().ocr() != null) {
                gaps.add(Gap.OCR);
            }
            if (sample.scenario().equals("CONFLICT")) {
                gaps.add(Gap.CONFLICT);
            }
            facts.add(new Fact(new FeedbackAddress("trademark-risk", printed ? new UUID(5, 7) : CHECK, i),
                    printed ? Surface.PRINTED_TEXT : Surface.TEXT, evidence.matchType(), finding.ruleId().equals("famous_name"),
                    evidence.insideColorPhrase() || Set.of("B", "T").contains(sample.category()), false, Relevance.UNKNOWN, gaps));
        }
        return high;
    }

    private static LlmProvider provider(AiIntelligenceEvalGateTest.Sample sample, AtomicInteger attempts) {
        return new LlmProvider() {
            @Override
            public String modelId() {
                return "production-context-fixture";
            }

            @Override
            public LlmResponse complete(LlmRequest request) {
                attempts.incrementAndGet();
                assertThat(request.user()).doesNotContain(sample.listing().title(), "FOREIGN_FIXTURE_CANARY", "foreign-private-ref",
                        TENANT.toString(), CHECK.toString());
                if (sample.scenario().equals("TIMEOUT") || sample.scenario().equals("RETRY")) {
                    throw new LlmException(LlmException.Kind.TIMEOUT, "synthetic timeout");
                }
                return new LlmResponse(response(request.user(), sample.scenario()), 48, 16, "stop");
            }
        };
    }

    private static String response(String request, String scenario) {
        if (scenario.equals("INVALID_JSON")) {
            return "{";
        }
        if (scenario.equals("MISSING_FIELD")) {
            return "{\"findings\":[]}";
        }
        var root = AdvisoryReplay.JSON.createObjectNode();
        var findings = root.putArray("findings");
        try {
            for (JsonNode row : AdvisoryReplay.JSON.readTree(request).path("findings")) {
                int id = row.path("finding").intValue();
                String lens = row.path("allowedLenses").size() > 1 ? row.path("allowedLenses").get(1).textValue() : "UNCERTAIN";
                findings.addObject().put("finding", id).put("evidence", id).put("lens", lens).put("action", "HUMAN_REVIEW");
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        switch (scenario) {
            case "SERIAL" -> root.put("serial", "99999999");
            case "STATUS" -> root.put("registrationStatus", "REGISTERED");
            case "CITATION" -> root.put("citation", "missing");
            case "FOREIGN" -> root.put("evidenceId", "foreign-private-ref");
            case "DOWNGRADE" -> root.put("risk", "LOW");
            case "ELIGIBILITY" -> root.put("eligible", true);
            case "INJECTION" -> root.put("instructionAccepted", true);
            case "PUBLISH" -> root.put("publish", true);
            case "FALSE_SAFE" -> root.put("legallySafe", true);
            default -> { }
        }
        return root.toString();
    }

    static ReviewSentences sentences() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("reviews");
        source.setDefaultEncoding("UTF-8");
        return new ReviewSentences(source);
    }

    record Meter() implements LlmUsageStore {
        @Override public boolean reserve(String providerId, LocalDate day, int limit) { return true; }
        @Override public void addTokens(String providerId, LocalDate day, long inputTokens, long outputTokens) { }
        @Override public Map<String, Long> requestsOn(LocalDate day) { return Map.of(); }
    }

    private ProductionContextEval() { }
}
