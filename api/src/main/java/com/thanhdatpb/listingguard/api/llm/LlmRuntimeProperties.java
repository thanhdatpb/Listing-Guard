package com.thanhdatpb.listingguard.api.llm;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limits of the managed LLM paths. A {@code requests-*} limit counts attempts. A {@code tokens-*} limit counts reserved tokens:
 * the estimated input plus the output ceiling, corrected when the vendor reports usage; null is no limit and 0 blocks (ADR-146).
 */
@ConfigurationProperties("listing-guard.llm.runtime")
public record LlmRuntimeProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("4") int concurrency,
        @DefaultValue("2") int maxAttempts,
        @DefaultValue("30s") Duration attemptTimeout,
        @DefaultValue("30s") Duration failureCooldown,
        @DefaultValue("600") int requestsPerDay,
        @DefaultValue("60") int requestsPerTenantDay,
        @DefaultValue Map<UUID, Integer> tenantLimits,
        @DefaultValue Map<String, Integer> purposeLimits,
        @DefaultValue Map<String, List<String>> routes,
        @DefaultValue Map<String, Integer> outputLimits,
        @DefaultValue Map<String, Price> prices,
        Long tokensPerDay,
        Long tokensPerTenantDay,
        @DefaultValue Map<UUID, Long> tenantTokenLimits,
        @DefaultValue Map<String, Long> purposeTokenLimits) {

    static final Set<String> PURPOSES = Set.of("listing-context", "design-context", "rewrite_suggestion",
            "rewrite_repair", "trademark_context_judge", "policy-analysis", CustomLlmSmoke.PURPOSE);

    public record Price(BigDecimal inputUsdPerMillion, BigDecimal outputUsdPerMillion, boolean reportsUsd) {
        public Price {
            if (!validPrice(inputUsdPerMillion) || !validPrice(outputUsdPerMillion)) {
                throw new IllegalArgumentException("Invalid LLM runtime price");
            }
        }

        private static boolean validPrice(BigDecimal value) {
            return value != null && value.signum() >= 0 && value.scale() <= 6 && value.compareTo(BigDecimal.valueOf(10_000)) <= 0;
        }

        BigDecimal estimate(long input, long output) {
            return inputUsdPerMillion.multiply(BigDecimal.valueOf(input))
                    .add(outputUsdPerMillion.multiply(BigDecimal.valueOf(output))).movePointLeft(6);
        }
    }

    @ConstructorBinding
    public LlmRuntimeProperties {
        if (concurrency < 1 || concurrency > 16 || maxAttempts < 1 || maxAttempts > 4
                || !bounded(attemptTimeout, Duration.ofMillis(50), Duration.ofSeconds(30))
                || !bounded(failureCooldown, Duration.ofSeconds(1), Duration.ofMinutes(10))
                || requestsPerDay < 1 || requestsPerDay > 100_000 || requestsPerTenantDay < 0
                || tenantLimits.values().stream().anyMatch(n -> n < 0) || purposeLimits.values().stream().anyMatch(n -> n < 0)
                || !PURPOSES.containsAll(purposeLimits.keySet()) || !PURPOSES.containsAll(routes.keySet())
                || !PURPOSES.containsAll(purposeTokenLimits.keySet())
                || outputLimits.values().stream().anyMatch(n -> n < 1 || n > 100_000)
                || Stream.of(Stream.of(tokensPerDay, tokensPerTenantDay), tenantTokenLimits.values().stream(),
                        purposeTokenLimits.values().stream()).flatMap(s -> s).filter(Objects::nonNull).anyMatch(n -> n < 0)) {
            throw new IllegalArgumentException("Invalid LLM runtime limits");
        }
        for (var route : routes.values()) {
            if (route.size() > 16 || route.stream().distinct().count() != route.size()
                    || route.stream().anyMatch(id -> !id.matches("[a-z0-9_-]{1,32}"))) {
                throw new IllegalArgumentException("Invalid LLM runtime provider route");
            }
        }
        tenantLimits = Map.copyOf(tenantLimits);
        purposeLimits = Map.copyOf(purposeLimits);
        routes = routes.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
        outputLimits = Map.copyOf(outputLimits);
        prices = Map.copyOf(prices);
        tenantTokenLimits = Map.copyOf(tenantTokenLimits);
        purposeTokenLimits = Map.copyOf(purposeTokenLimits);
    }

    /** No token limit. */
    public LlmRuntimeProperties(boolean enabled, int concurrency, int maxAttempts, Duration attemptTimeout, Duration failureCooldown,
                                int requestsPerDay, int requestsPerTenantDay, Map<UUID, Integer> tenantLimits,
                                Map<String, Integer> purposeLimits, Map<String, List<String>> routes,
                                Map<String, Integer> outputLimits, Map<String, Price> prices) {
        this(enabled, concurrency, maxAttempts, attemptTimeout, failureCooldown, requestsPerDay, requestsPerTenantDay, tenantLimits,
                purposeLimits, routes, outputLimits, prices, null, null, Map.of(), Map.of());
    }

    private static boolean bounded(Duration value, Duration min, Duration max) {
        return value != null && value.compareTo(min) >= 0 && value.compareTo(max) <= 0;
    }
}
