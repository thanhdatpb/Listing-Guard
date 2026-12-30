package com.thanhdatpb.listingguard.api.listingreview;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Gap;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Relevance;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Status;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Fact;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Input;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Surface;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.FeedbackAddress;
import com.thanhdatpb.listingguard.api.llm.LlmCache;
import com.thanhdatpb.listingguard.api.llm.LlmClient;
import com.thanhdatpb.listingguard.api.llm.LlmUsageStore;
import com.thanhdatpb.listingguard.rag.llm.ScriptedLlmProvider;
import com.thanhdatpb.listingguard.trademark.MatchType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.ResourceBundleMessageSource;

class ContextIntelligenceTest {
    private static final UUID TENANT = new UUID(0, 1);
    private static final FeedbackAddress FINDING = new FeedbackAddress("trademark-risk", new UUID(0, 2), 18);
    private static final Fact ORDINARY = new Fact(FINDING, Surface.TEXT, MatchType.EXACT, false, true, false,
            Relevance.NICE_NO_OVERLAP, List.of(Gap.GOODS_SERVICES, Gap.POLICY));
    private static final String VALID = """
            {"findings":[{"finding":0,"evidence":0,"lens":"POSSIBLE_ORDINARY_USAGE","action":"CHECK_CONTEXT"}]}
            """;

    @Test
    void validatesEvidenceAndChargesTenantQuotaWithoutCaching() {
        var provider = new ScriptedLlmProvider("fixture", VALID);
        var service = service(provider, 2, 8192);
        var input = input(true, ORDINARY);
        for (int i = 0; i < 2; i++) {
            var advice = service.advise(TENANT, Locale.ENGLISH, () -> input);
            assertThat(advice.status()).isEqualTo(Status.AVAILABLE);
            assertThat(advice.explanations()).singleElement().satisfies(explanation -> {
                assertThat(explanation.finding()).isEqualTo(FINDING);
                assertThat(explanation.evidenceReferences()).containsExactly("SCAN_FINDING", "MATCHED_CATALOG_NICE_CLASSES");
                assertThat(explanation.contextExplanation()).contains("ordinary usage");
                assertThat(explanation.humanReview()).isTrue();
            });
            assertThat(advice.usage().model()).isEqualTo("fixture");
            assertThat(advice.usage().estimatedCostUsd()).isNotNull();
        }
        assertThat(service.advise(TENANT, Locale.ENGLISH, () -> input).status()).isEqualTo(Status.BUDGET_EXHAUSTED);
        assertThat(provider.requests()).hasSize(2);
    }

    @Test
    void abstainsForUnverifiedCatalogAndSkipsWhenContextAddsLittle() {
        var provider = new ScriptedLlmProvider("fixture", VALID);
        var service = service(provider, 10, 8192);
        var clear = new Fact(FINDING, Surface.TEXT, MatchType.EXACT, false, false, false, Relevance.NICE_OVERLAP, List.of());
        assertThat(service.advise(TENANT, Locale.ENGLISH, () -> input(true)).status()).isEqualTo(Status.NO_FINDINGS);
        assertThat(service.advise(TENANT, Locale.ENGLISH, () -> input(true, clear)).status()).isEqualTo(Status.NOT_NEEDED);
        assertThat(service.advise(TENANT, Locale.ENGLISH, () -> input(false, ORDINARY)).status()).isEqualTo(Status.ABSTAINED);
        assertThat(provider.requests()).isEmpty();
    }

    @Test
    void rejectsOversizeBeforeTheProviderAndRequiresAbstentionOnConflict() {
        var provider = new ScriptedLlmProvider("fixture", VALID);
        var budget = service(provider, 10, 1000);
        assertThat(budget.advise(TENANT, Locale.ENGLISH, () -> input(true, ORDINARY)).status()).isEqualTo(Status.BUDGET_EXHAUSTED);
        assertThat(provider.requests()).isEmpty();

        var conflict = new Fact(FINDING, Surface.TEXT, MatchType.EXACT, false, true, false, Relevance.UNKNOWN, List.of(Gap.CONFLICT));
        var response = service(provider, 10, 8192).advise(TENANT, Locale.ENGLISH, () -> input(true, conflict));
        assertThat(response.status()).isEqualTo(Status.INVALID_OUTPUT);
        assertThat(response.explanations()).singleElement().satisfies(row -> {
            assertThat(row.missingEvidence()).containsExactly(Gap.CONFLICT);
            assertThat(row.nextAction()).isEqualTo(ContextAdvisory.Action.HUMAN_REVIEW);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{",
            "{}",
            "{\"findings\":[]} {}",
            "{\"findings\":[{\"finding\":0,\"evidence\":1,\"lens\":\"UNCERTAIN\",\"action\":\"HUMAN_REVIEW\"}]}",
            "{\"findings\":[{\"finding\":0,\"finding\":0,\"evidence\":0,\"lens\":\"UNCERTAIN\",\"action\":\"HUMAN_REVIEW\"}]}",
            "{\"findings\":[{\"finding\":0,\"evidence\":0,\"lens\":\"RELATED_NAME\",\"action\":\"CHECK_CONTEXT\"}]}",
            "{\"findings\":[{\"finding\":0,\"evidence\":0,\"lens\":\"UNCERTAIN\",\"action\":\"CHECK_CONTEXT\"}]}"
    })
    void refusesMalformedOrUnsupportedAdvice(String reply) {
        var provider = new ScriptedLlmProvider("fixture", reply);
        var result = service(provider, 10, 8192).advise(TENANT, Locale.ENGLISH, () -> input(true, ORDINARY));
        assertThat(result.status()).isEqualTo(Status.INVALID_OUTPUT);
        assertThat(result.explanations()).singleElement().satisfies(explanation -> {
            assertThat(explanation.finding()).isEqualTo(FINDING);
            assertThat(explanation.humanReview()).isTrue();
        });
    }

    private static Input input(boolean verified, Fact... facts) {
        return new Input("ETSY", "catalog-1", "rules-1", verified, List.of(facts), List.of());
    }

    private static ContextIntelligence service(ScriptedLlmProvider provider, int budget, int bytes) {
        var clock = Clock.systemUTC();
        var usage = new LlmUsageStore() {
            private int contextAttempts;

            @Override public synchronized boolean reserve(String providerId, LocalDate day, int limit) {
                return !providerId.startsWith("context:") || contextAttempts++ < limit;
            }
            @Override public void addTokens(String providerId, LocalDate day, long inputTokens, long outputTokens) { }
            @Override public Map<String, Long> requestsOn(LocalDate day) { return Map.of(); }
        };
        var llm = new LlmClient(List.of(new LlmClient.Endpoint("fixture", provider, 10, 10, true, false)), usage,
                new LlmCache(2, Duration.ofMinutes(1), clock), clock);
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("reviews");
        messages.setDefaultEncoding("UTF-8");
        return new ContextIntelligence(llm, new ReviewSentences(messages), TENANT.toString(), budget, bytes,
                "fixture", BigDecimal.ONE, BigDecimal.ONE);
    }
}
