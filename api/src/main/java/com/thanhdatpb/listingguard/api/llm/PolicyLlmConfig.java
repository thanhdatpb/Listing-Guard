package com.thanhdatpb.listingguard.api.llm;

import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * The policy analyzer's own model route. It follows the same route policy as the shared client (ADR-146): in free-only mode an
 * address that is not this machine needs a declared free price and the date it was verified.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "listing-guard.analyzer", name = "enabled", havingValue = "true")
class PolicyLlmConfig {

    private static final Logger log = LoggerFactory.getLogger(PolicyLlmConfig.class);

    @Bean
    LlmRoutePolicy.Decision policyLlmRoute(
            @Value("${listing-guard.analyzer.llm.base-url:}") String baseUrl,
            @Value("${listing-guard.analyzer.llm.model:}") String model,
            @Value("${listing-guard.analyzer.llm.pricing:}") String pricing,
            @Value("${listing-guard.analyzer.llm.verified-on:}") String verifiedOn,
            @Value("${listing-guard.llm.free-only:true}") boolean freeOnly,
            @Value("${listing-guard.llm.free-only-max-age-days:180}") int maxAgeDays,
            Environment environment, ObjectProvider<Clock> clock) {
        if (baseUrl.isBlank()) {
            // Nothing to decide: the provider refuses an empty address itself.
            return new LlmRoutePolicy.Decision(null, null);
        }
        var declared = pricing.isBlank() ? null
                : LlmRoutePolicy.Pricing.valueOf(pricing.strip().toUpperCase(Locale.ROOT).replace('-', '_'));
        var decision = LlmRoutePolicy.decide(declared, verifiedOn, null, LlmRoutePolicy.vendor(null, baseUrl), model.strip(), baseUrl,
                freeOnly, maxAgeDays, LlmRoutePolicy.developmentProfile(environment), today(clock));
        if (!decision.allowed()) {
            log.warn("The policy analyzer model is never called and policy checks are unavailable: {}", decision.blockedReason());
        }
        return decision;
    }

    @Bean
    LlmProvider policyLlmProvider(
            @Value("${listing-guard.analyzer.llm.base-url:}") String baseUrl,
            @Value("${listing-guard.analyzer.llm.model:}") String model,
            @Value("${LISTING_GUARD_ANALYZER_LLM_API_KEY:}") String key,
            @Value("${listing-guard.analyzer.llm.json-mode:true}") boolean jsonMode,
            @Value("${listing-guard.llm.free-only:true}") boolean freeOnly,
            LlmRoutePolicy.Decision policyLlmRoute, ObjectProvider<Clock> clock) {
        var provider = new ApiLlmProvider(baseUrl, model, key, jsonMode,
                new VendorDialect(LlmRoutePolicy.vendor(null, baseUrl), freeOnly, true, true));
        return new LlmProvider() {
            @Override
            public String modelId() {
                return provider.modelId();
            }

            @Override
            public LlmResponse complete(LlmRequest request) {
                if (!policyLlmRoute.allowedOn(today(clock))) {
                    throw new LlmException(LlmException.Kind.BAD_STATUS, "Policy LLM route is not allowed");
                }
                return provider.complete(request);
            }
        };
    }

    private static LocalDate today(ObjectProvider<Clock> clock) {
        return LocalDate.ofInstant(clock.getIfAvailable(Clock::systemUTC).instant(), ZoneOffset.UTC);
    }
}
