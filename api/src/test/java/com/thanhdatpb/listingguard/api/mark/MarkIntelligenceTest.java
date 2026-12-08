package com.thanhdatpb.listingguard.api.mark;

import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.plan.PlanService;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningRequest;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningResponse;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MarkIntelligenceTest {

    private static final AuthenticatedClient CLIENT = new AuthenticatedClient(
            UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"), "client-1",
            UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb").toString());

    private MarkIntelligenceService service(TrademarkCatalogRuntime runtime, PlanService plans,
                                            PhraseScreeningService phraseScreening) {
        return new MarkIntelligenceService(org.mockito.Mockito.mock(JdbcTemplate.class), runtime, plans,
                phraseScreening);
    }

    @Nested
    class Lookup {
        @Test
        void echoesNormalizedTextAndReturnsEmptyWhenNoBundle() {
            TrademarkCatalogRuntime runtime = org.mockito.Mockito.mock(TrademarkCatalogRuntime.class);
            when(runtime.ready()).thenReturn(false);
            MarkIntelligenceService s = service(runtime,
                    org.mockito.Mockito.mock(PlanService.class),
                    org.mockito.Mockito.mock(PhraseScreeningService.class));

            MarkLookupResult result = s.lookup(CLIENT, "  BLUE  ", List.of(), 0, 20);

            assertThat(result.normalized()).isEqualTo("blue");
            assertThat(result.catalogVersion()).isNull();
            assertThat(result.bundleVersion()).isNull();
            assertThat(result.distinctiveness()).isNull();
            assertThat(result.serials()).isEmpty();
            assertThat(result.totalSerials()).isZero();
            assertThat(result.sourceLinks()).isEmpty();
        }
    }

    @Nested
    class DataVersions {
        @Test
        void returnsNullsWhenNothingConfigured() {
            TrademarkCatalogRuntime runtime = org.mockito.Mockito.mock(TrademarkCatalogRuntime.class);
            when(runtime.ready()).thenReturn(false);
            MarkIntelligenceService s = service(runtime,
                    org.mockito.Mockito.mock(PlanService.class),
                    org.mockito.Mockito.mock(PhraseScreeningService.class));

            DataVersionsResult result = s.dataVersions();

            assertThat(result.catalog().version()).isNull();
            assertThat(result.bundle()).isNull();
            assertThat(result.scorer()).isNull();
        }
    }

    @Nested
    class Screen {
        @Test
        void mapsFindingsToCandidates() {
            PlanService plans = org.mockito.Mockito.mock(PlanService.class);
            var admission = new PlanService.Admission(CLIENT.id(), true, "pack", 1000);
            when(plans.requirePack(eq(CLIENT.id()), ArgumentMatchers.any())).thenReturn(admission);
            PhraseScreeningService phraseScreening = org.mockito.Mockito.mock(PhraseScreeningService.class);
            var finding = new com.thanhdatpb.listingguard.api.phrase.PhraseScreeningResponse.PhraseFindingView(
                "RULE", RiskLevel.MEDIUM, com.thanhdatpb.listingguard.trademark.PhraseScreening.Source.CATALOG,
                "BLUE", MatchType.EXACT, List.of(), null, 0L, List.of(), List.of(),
                "phrase", 0, 4, List.of(), null);
            var row = new com.thanhdatpb.listingguard.api.phrase.PhraseScreeningResponse.PhraseRowView(
                "BLUE mug", null, null, null, false, List.of(), List.of(), List.of(finding));
            var summary = new com.thanhdatpb.listingguard.trademark.PhraseScreening.PhraseSummary(0, 1, 0, 0, 0, 0);
            var response = new com.thanhdatpb.listingguard.api.phrase.PhraseScreeningResponse("v1", "ETSY", "ruleset-1",
                    null, null, null, summary, List.of(row), null);
            when(phraseScreening.screen(any(), any(PhraseScreeningRequest.class))).thenReturn(response);

            MarkIntelligenceService s = service(org.mockito.Mockito.mock(TrademarkCatalogRuntime.class), plans,
                    phraseScreening);

            MarkScreenResult result = s.screen(CLIENT, List.of("BLUE mug"));

            assertThat(result.totalPhrases()).isOne();
            assertThat(result.phrases()).hasSize(1);
            assertThat(result.phrases().getFirst().text()).isEqualTo("BLUE mug");
            var c = result.phrases().getFirst().candidates().getFirst();
            assertThat(c.mark()).isEqualTo("BLUE");
            assertThat(c.riskScore()).isNull();
            assertThat(c.proposedRiskLevel()).isEqualTo(RiskLevel.MEDIUM);
            assertThat(c.reasons()).isEmpty();
            verify(plans).charge(admission);
        }
    }
}
