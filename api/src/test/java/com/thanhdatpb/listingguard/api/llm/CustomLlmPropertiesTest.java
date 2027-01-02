package com.thanhdatpb.listingguard.api.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class CustomLlmPropertiesTest {
    @Test
    void offNeedsNoKeyAndReadinessKeepsSecretsOutOfDiagnostics() {
        assertThat(settings(false, "", "").readiness()).isEqualTo(CustomLlmProperties.Readiness.DISABLED);
        assertThat(settings(true, CustomLlmProperties.BASE_URL, "").readiness()).isEqualTo(CustomLlmProperties.Readiness.MISSING_KEY);
        var configured = settings(true, CustomLlmProperties.BASE_URL, "synthetic-credential");
        assertThat(configured.readiness()).isEqualTo(CustomLlmProperties.Readiness.BLOCKED_UNVERIFIED);
        assertThat(configured.toString()).doesNotContain("synthetic-credential", CustomLlmProperties.BASE_URL);
    }

    @Test
    void onlyTheGatewayHttpsEndpointIsAccepted() {
        for (String base : new String[] {"http://codex-api.2007.stream/v1", "https://codex-api.2007.stream.evil.invalid/v1",
                CustomLlmProperties.BASE_URL + "?x=1", CustomLlmProperties.BASE_URL + "#fragment",
                "https://user@codex-api.2007.stream/v1", "https://codex-api.2007.stream:8443/v1",
                "http://127.0.0.1:1234/v1", "https://codex-api.2007.stream/other"}) {
            assertThat(settings(true, base, "synthetic").readiness()).isEqualTo(CustomLlmProperties.Readiness.INVALID_CONFIGURATION);
        }
    }

    @Test
    void manuallyLabellingTheGatewayAsFreeCannotAddItToStandardRouting() {
        var today = LocalDate.of(2027, 1, 2);
        for (boolean freeOnly : new boolean[] {true, false}) {
            assertThat(LlmRoutePolicy.decide(LlmRoutePolicy.Pricing.FREE_ENDPOINT, today.toString(), null,
                    LlmRoutePolicy.Vendor.OTHER, "gpt-6.3-astra:medium", CustomLlmProperties.BASE_URL, freeOnly, 180, true, today)
                    .allowed()).isFalse();
        }
    }

    private static CustomLlmProperties settings(boolean enabled, String base, String key) {
        return new CustomLlmProperties(enabled, base, key, "gpt-6.3-astra:medium", false, null,
                Duration.ofSeconds(5), Duration.ofSeconds(30), 30, 2);
    }
}
