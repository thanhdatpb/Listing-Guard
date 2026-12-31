package com.thanhdatpb.listingguard.api.listingreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Status;
import com.thanhdatpb.listingguard.api.llm.LlmCache;
import com.thanhdatpb.listingguard.api.llm.LlmClient;
import com.thanhdatpb.listingguard.api.llm.LlmUsageStore;
import com.thanhdatpb.listingguard.api.trademark.CatalogDates;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.ScriptedLlmProvider;
import com.thanhdatpb.listingguard.trademark.FindingSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;

/** AI-MM01: what of a checked design is handed to {@link ContextIntelligence}, and what stands when the model fails. Every mark is made up. */
class DesignExplanationTest {

    private static final UUID TENANT = new UUID(0, 1);
    private static final UUID CHECK = new UUID(0, 2);

    private final List<ReviewContextEvidence.Candidate> resolved = new ArrayList<>();

    @Test
    void aProviderThatTimesOutOrAnswersNonsenseLeavesTheFindingsToAPerson() {
        var timeout = new ScriptedLlmProvider("fixture", "{}").failWhen(request -> true, new LlmException(LlmException.Kind.TIMEOUT, "timed out"));
        ContextAdvisory timedOut = explain(timeout, TENANT);
        assertThat(timedOut.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(timedOut.explanations()).singleElement().satisfies(row -> {
            assertThat(row.finding().checkId()).isEqualTo(CHECK);
            assertThat(row.nextAction()).isEqualTo(ContextAdvisory.Action.HUMAN_REVIEW);
        });

        var nonsense = new ScriptedLlmProvider("fixture", "{\"findings\":[{\"finding\":9,\"evidence\":9,\"lens\":\"UNCERTAIN\",\"action\":\"HUMAN_REVIEW\"}]}");
        ContextAdvisory advice = explain(nonsense, TENANT);
        assertThat(advice.status()).isEqualTo(Status.INVALID_OUTPUT);
        assertThat(advice.explanations()).singleElement().satisfies(row -> {
            assertThat(row.finding().checkId()).isEqualTo(CHECK);
            assertThat(row.humanReview()).isTrue();
        });
    }

    @Test
    void onlyDerivedFactsReachTheModelAndAtMostFiveFindings() {
        var provider = new ScriptedLlmProvider("fixture", "{}");
        explain(provider, TENANT);
        assertThat(resolved).hasSize(ListingReviewService.MAX_CAUSES).allSatisfy(candidate -> {
            assertThat(candidate.field()).isEqualTo("printed_text");
            assertThat(candidate.address().checkId()).isEqualTo(CHECK);
        });
        assertThat(resolved.get(0).sourceIds()).containsExactly("uspto:90000000");
        assertThat(provider.requests()).singleElement().satisfies(request -> assertThat(request.user() + request.system())
                .doesNotContain("Zorvex", "90000000", CHECK.toString(), TENANT.toString()));
    }

    @Test
    void aTenantThatIsNotListedReachesNoModel() {
        var provider = new ScriptedLlmProvider("fixture", "{}");
        assertThat(explain(provider, new UUID(0, 9)).status()).isEqualTo(Status.DISABLED);
        assertThat(provider.requests()).isEmpty();
        assertThat(resolved).isEmpty();
    }

    private ContextAdvisory explain(ScriptedLlmProvider provider, UUID client) {
        var evidence = mock(ReviewContextEvidence.class);
        when(evidence.resolve(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            resolved.clear();
            resolved.addAll(invocation.getArgument(8));
            var fact = new ContextIntelligence.Fact(resolved.get(0).address(), ContextIntelligence.Surface.PRINTED_TEXT, null, false, false, false,
                    ContextAdvisory.Relevance.UNKNOWN, List.of(ContextAdvisory.Gap.OCR));
            return new ContextIntelligence.Input("ETSY", "catalog-1", "rules-1", true, List.of(fact), List.of());
        });
        var dates = mock(CatalogDates.class);
        when(dates.of("catalog-1")).thenReturn(Optional.of(LocalDate.now()));
        List<DesignExplanation.Finding> findings = IntStream.range(0, 7).mapToObj(i -> new DesignExplanation.Finding(i, "trademark-risk", "mark",
                FindingSource.CATALOG, "Zorvex " + i, "9000000" + i)).toList();
        return new DesignExplanation(intelligence(provider), evidence, dates).explain(
                new DesignExplanation.Request(client, CHECK, "ETSY", "catalog-1", "rules-1", true, null, Set.of(), findings), Locale.ENGLISH);
    }

    private static ContextIntelligence intelligence(ScriptedLlmProvider provider) {
        var clock = Clock.systemUTC();
        var usage = new LlmUsageStore() {
            @Override public boolean reserve(String providerId, LocalDate day, int limit) {
                return true;
            }

            @Override public void addTokens(String providerId, LocalDate day, long inputTokens, long outputTokens) {
            }

            @Override public Map<String, Long> requestsOn(LocalDate day) {
                return Map.of();
            }
        };
        var llm = new LlmClient(List.of(new LlmClient.Endpoint("fixture", provider, 10, 10, true, false)), usage,
                new LlmCache(2, Duration.ofMinutes(1), clock), clock);
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("reviews");
        messages.setDefaultEncoding("UTF-8");
        return new ContextIntelligence(llm, new ReviewSentences(messages), TENANT.toString(), 10, 8192, "fixture", BigDecimal.ONE, BigDecimal.ONE);
    }
}
