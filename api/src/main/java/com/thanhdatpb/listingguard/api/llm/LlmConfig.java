package com.thanhdatpb.listingguard.api.llm;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Builds the shared {@link LlmClient} (ADR-036). With {@code listing-guard.llm.enabled=false} (the default) it is the disabled
 * client: no provider object is built, no key is read. With it on, a provider that is not enabled or has no key is skipped and,
 * when none has a key, the application refuses to start, as ADR-012 item 5 does for an empty embedding key. A provider that may
 * not be called (ADR-146: free-only, deployment, model alias) is never built; if that leaves none, the application starts and the
 * AI features are unavailable.
 */
@Configuration
@EnableConfigurationProperties({LlmProperties.class, LlmRuntimeProperties.class, CustomLlmProperties.class})
public class LlmConfig {

    private static final Logger log = LoggerFactory.getLogger(LlmConfig.class);
    private static final Logger audit = LoggerFactory.getLogger(LlmClient.AUDIT_LOGGER);
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern GROUP = Pattern.compile("[a-z0-9._-]{1,50}");

    /** A provider that may be called. */
    private record Route(LlmProperties.Provider provider, LlmRoutePolicy.Vendor vendor, LlmRoutePolicy.Decision decision) {

        /** Whose quota it spends: the declared group, else the vendor host. A stub on this machine has an account of its own. */
        String account() {
            if (!provider.accountGroup().isEmpty()) {
                return provider.accountGroup();
            }
            String host = LlmRoutePolicy.host(provider.baseUrl());
            if (host.isEmpty() || LlmRoutePolicy.loopback(provider.baseUrl())) {
                return provider.id();
            }
            return host.substring(Math.max(0, host.length() - 50));
        }
    }

    @Bean
    LlmRuntime llmRuntime(LlmRuntimeProperties settings, JdbcTemplate jdbc, PlatformTransactionManager manager) {
        return new LlmRuntime(settings, new JdbcLlmBudget(jdbc, manager));
    }

    @Bean
    public LlmClient llmClient(LlmProperties properties, ObjectProvider<JdbcTemplate> jdbc, Clock clock, LlmRuntime runtime,
                               Environment environment, CustomLlmProperties custom) {
        if (custom.enabled()) {
            log.info("LLM provider custom pricing={} readiness={}", CustomLlmProperties.PRICING, custom.readiness());
        }
        if (!properties.enabled()) {
            return LlmClient.disabled(clock);
        }
        if (!properties.freeOnly()) {
            log.warn("listing-guard.llm.free-only=false: a route that costs money may be called");
        }
        List<LlmClient.Endpoint> endpoints = endpoints(properties, LlmRoutePolicy.developmentProfile(environment),
                LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC));
        endpoints.forEach(endpoint -> log.info("LLM provider {} model {} ({} requests/min, {}/day, listing text {}, personal data {}{}{})",
                endpoint.id(), endpoint.provider().modelId(), endpoint.requestsPerMinute(), endpoint.requestsPerDay(),
                endpoint.listingTextAllowed() ? "allowed" : "not allowed", endpoint.personalDataAllowed() ? "allowed" : "not allowed",
                endpoint.limits().account() == null ? "" : ", shares account " + endpoint.limits().account().name(),
                endpoint.limits().freeUntil() == null ? "" : ", free-only until " + endpoint.limits().freeUntil()));
        if (!runtime.enabled() && endpoints.stream().anyMatch(endpoint -> endpoint.limits().tokensPerDay() != null)) {
            log.warn("tokens-per-day of an LLM provider is counted only with listing-guard.llm.runtime.enabled=true");
        }
        // The generic cache has no authorization or revision identity. API calls must use their own verified results.
        return new LlmClient(endpoints, new JdbcLlmUsageStore(jdbc.getObject()), null, clock, runtime);
    }

    /** The routes that may be called today, each built as the client uses it. */
    static List<LlmClient.Endpoint> endpoints(LlmProperties properties, boolean development, LocalDate today) {
        List<Route> routes = routes(properties, development, today);
        Map<String, LlmClient.Account> accounts = accounts(routes);
        return routes.stream().map(route -> endpoint(route, accounts.get(route.account()), properties.freeOnly())).toList();
    }

    private static List<Route> routes(LlmProperties properties, boolean development, LocalDate today) {
        List<Route> routes = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        boolean keyed = false;
        for (LlmProperties.Provider provider : properties.providers()) {
            if (provider.id() == null || !ID.matcher(provider.id()).matches() || !ids.add(provider.id())) {
                throw new IllegalStateException("listing-guard.llm.providers needs a unique id of [a-z0-9_-]{1,32}");
            }
            if (CustomLlmProperties.ID.equals(provider.id())) {
                log.warn("LLM provider id custom is reserved for the synthetic staging gateway");
                continue;
            }
            var vendor = LlmRoutePolicy.vendor(provider.vendor(), provider.baseUrl());
            if (!provider.enabledFor(vendor) || !provider.usable()) {
                log.info("LLM provider '{}' {} and is skipped", provider.id(),
                        provider.enabledFor(vendor) ? "has no key" : "is not enabled");
                continue;
            }
            keyed = true;
            if (provider.requestsPerMinute() < 1 || provider.requestsPerDay() < 1) {
                throw new IllegalStateException("LLM provider '" + provider.id() + "' needs requests-per-minute and requests-per-day"
                        + " of at least 1");
            }
            if (provider.model().isEmpty()) {
                throw new IllegalStateException("LLM provider '" + provider.id() + "' needs a model");
            }
            if (!provider.accountGroup().isEmpty() && !GROUP.matcher(provider.accountGroup()).matches()) {
                throw new IllegalStateException("account-group of LLM provider '" + provider.id() + "' must be [a-z0-9._-]{1,50}");
            }
            var decision = LlmRoutePolicy.decide(provider.pricing(), provider.verifiedOn(), provider.deployment(), vendor,
                    provider.model(), provider.baseUrl(), properties.freeOnly(), properties.freeOnlyMaxAgeDays(), development, today);
            if (!decision.allowed()) {
                log.warn("LLM provider '{}' model {} is never called: {}", provider.id(), provider.model(), decision.blockedReason());
                audit.info("llm_route provider={} model={} outcome=BLOCKED", provider.id(), provider.model());
                continue;
            }
            routes.add(new Route(provider, vendor, decision));
        }
        if (!keyed) {
            throw new IllegalStateException("listing-guard.llm.enabled=true but no provider has a key: set one of "
                    + "LISTING_GUARD_LLM_GROQ_KEY, LISTING_GUARD_LLM_CLOUDFLARE_KEY, LISTING_GUARD_LLM_GEMINI_KEY, "
                    + "LISTING_GUARD_LLM_OPENROUTER_KEY or LISTING_GUARD_LLM_NVIDIA_KEY (docs/llm.md)");
        }
        if (routes.isEmpty()) {
            log.error("listing-guard.llm.enabled=true but no provider with a key may be called: the AI features are unavailable");
        }
        return routes;
    }

    /** Two or more routes of one account share its smallest limits. */
    private static Map<String, LlmClient.Account> accounts(List<Route> routes) {
        Map<String, LlmClient.Account> accounts = new HashMap<>();
        routes.stream().collect(Collectors.groupingBy(Route::account)).forEach((name, members) -> {
            if (members.size() < 2) {
                return;
            }
            accounts.put(name, new LlmClient.Account(name, members.stream().map(route -> route.provider().id()).toList(),
                    members.stream().mapToInt(route -> route.provider().requestsPerMinute()).min().orElseThrow(),
                    members.stream().mapToInt(route -> route.provider().requestsPerDay()).min().orElseThrow(),
                    members.stream().map(route -> route.provider().tokensPerDay()).filter(Objects::nonNull)
                            .min(Long::compare).orElse(null)));
        });
        return accounts;
    }

    private static LlmClient.Endpoint endpoint(Route route, LlmClient.Account account, boolean freeOnly) {
        var provider = route.provider();
        var dialect = new VendorDialect(route.vendor(), freeOnly, provider.disableReasoning(), provider.zeroDataRetention());
        return new LlmClient.Endpoint(provider.id(), new OpenAiCompatibleProvider(provider.id(), provider.baseUrl(), provider.model(),
                provider.key(), provider.jsonMode(), dialect), provider.requestsPerMinute(), provider.requestsPerDay(),
                provider.listingTextAllowed(), provider.personalDataAllowed(), new LlmClient.Limits(account,
                route.decision().freeUntil(), provider.maxInputTokens(), provider.maxOutputTokens(), provider.tokensPerDay()));
    }
}
