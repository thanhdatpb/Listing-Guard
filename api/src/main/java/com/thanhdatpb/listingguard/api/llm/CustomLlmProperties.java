package com.thanhdatpb.listingguard.api.llm;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Operator-owned configuration for the unverified gateway. No listing request can supply these values. */
@ConfigurationProperties("listing-guard.llm.custom")
public record CustomLlmProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String baseUrl,
        @DefaultValue("") String key,
        @DefaultValue("gpt-6.3-astra:medium") String model,
        @DefaultValue("false") boolean jsonMode,
        Double temperature,
        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("30s") Duration requestTimeout,
        @DefaultValue("30") int requestsPerDay,
        @DefaultValue("2") int requestsPerMinute) {

    /** The route id of the gateway in the ledger, and the purpose its synthetic runs are counted under. */
    public static final String ID = "custom";
    public static final String PURPOSE = "custom-synthetic";
    static final String HOST = "codex-api.2007.stream";
    static final String BASE_URL = "https://" + HOST + "/v1";
    static final LlmRoutePolicy.Pricing PRICING = LlmRoutePolicy.Pricing.UNVERIFIED;

    public CustomLlmProperties {
        baseUrl = baseUrl == null ? "" : baseUrl;
        key = key == null ? "" : key;
        model = model == null ? "" : model;
    }

    public enum Readiness { DISABLED, MISSING_KEY, INVALID_CONFIGURATION, BLOCKED_UNVERIFIED }

    /** Configuration only. Reading readiness never makes an external request. */
    public Readiness readiness() {
        if (!enabled) {
            return Readiness.DISABLED;
        }
        if (key.isBlank()) {
            return Readiness.MISSING_KEY;
        }
        if ((!BASE_URL.equals(baseUrl) && !(BASE_URL + "/").equals(baseUrl))
                || !model.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}")
                || key.chars().anyMatch(c -> c < 33 || c > 126)
                || temperature != null && (!Double.isFinite(temperature) || temperature < 0 || temperature > 2)
                || !timeout(connectTimeout, Duration.ofSeconds(5)) || !timeout(requestTimeout, Duration.ofSeconds(30))
                || requestsPerDay < 1 || requestsPerDay > 30 || requestsPerMinute < 1 || requestsPerMinute > 2) {
            return Readiness.INVALID_CONFIGURATION;
        }
        return Readiness.BLOCKED_UNVERIFIED;
    }

    private static boolean timeout(Duration value, Duration ceiling) {
        return value.compareTo(Duration.ofMillis(50)) >= 0 && value.compareTo(ceiling) <= 0;
    }

    @Override
    public String toString() {
        return "CustomLlmProperties[enabled=" + enabled + ", readiness=" + readiness() + "]";
    }
}
