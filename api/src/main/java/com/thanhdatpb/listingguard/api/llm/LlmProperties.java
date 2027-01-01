package com.thanhdatpb.listingguard.api.llm;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Free-tier LLM providers and the trademark context judge (ADR-036), and which routes may be called at all (ADR-146). Everything is
 * off by default.
 *
 * @param enabled            the shared client; false means no key is read and no request is ever made
 * @param providers          tried in this order; an entry that is not enabled or has no key is skipped
 * @param freeOnly           call only routes whose declared price is free and was verified recently
 * @param freeOnlyMaxAgeDays how long a verification of a price holds
 */
@ConfigurationProperties(prefix = "listing-guard.llm")
public record LlmProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue List<Provider> providers,
        @DefaultValue Cache cache,
        @DefaultValue Judge judge,
        @DefaultValue("true") boolean freeOnly,
        @DefaultValue("180") int freeOnlyMaxAgeDays) {

    @ConstructorBinding
    public LlmProperties {
        if (freeOnlyMaxAgeDays < 1 || freeOnlyMaxAgeDays > 366) {
            throw new IllegalArgumentException("listing-guard.llm.free-only-max-age-days must be 1 to 366");
        }
    }

    public LlmProperties(boolean enabled, List<Provider> providers, Cache cache, Judge judge) {
        this(enabled, providers, cache, judge, true, 180);
    }

    /**
     * @param id                  short stable name, {@code [a-z0-9_-]{1,32}}; it names the daily counter, so renaming resets it
     * @param model               a specific model version, never an alias (ADR-011 item 4)
     * @param key                 the secret, from an environment variable; never printed
     * @param listingTextAllowed  may receive a client's listing text; false until the maintainer has read the provider's terms
     * @param personalDataAllowed may receive personalization text; false for every provider unless the terms say so
     * @param jsonMode            send {@code response_format: json_object}; turn off for a vendor or model that rejects it
     * @param enabled             false leaves the entry unused even with a key; null (not declared, or an empty variable) is on, except
     *                            for OpenRouter and NVIDIA, which are off until turned on
     * @param vendor              only to give a loopback stub the rules of a vendor; otherwise the host says it
     * @param deployment          where the route may run; null is production, and development only for NVIDIA
     * @param pricing             what a request costs; null is unverified (a loopback address is a model on this machine)
     * @param verifiedOn          ISO date the price was last checked against the vendor
     * @param accountGroup        routes of one group share the smallest of their limits; blank is the host of the base URL
     * @param maxInputTokens      largest estimated prompt sent to the route, 0 for no limit
     * @param maxOutputTokens     largest answer asked of the route, 0 for no limit
     * @param tokensPerDay        reserved tokens a UTC day, null for no limit; counted by the runtime
     * @param capabilities        what the model can do, as declared
     * @param disableReasoning    ask OpenRouter or NVIDIA not to spend output tokens on reasoning
     * @param zeroDataRetention   ask OpenRouter only for endpoints that keep nothing
     */
    public record Provider(
            String id,
            String baseUrl,
            @DefaultValue("") String model,
            @DefaultValue("") String key,
            @DefaultValue("10") int requestsPerMinute,
            @DefaultValue("100") int requestsPerDay,
            @DefaultValue("false") boolean listingTextAllowed,
            @DefaultValue("false") boolean personalDataAllowed,
            @DefaultValue("true") boolean jsonMode,
            Boolean enabled,
            LlmRoutePolicy.Vendor vendor,
            LlmRoutePolicy.Deployment deployment,
            LlmRoutePolicy.Pricing pricing,
            @DefaultValue("") String verifiedOn,
            @DefaultValue("") String accountGroup,
            @DefaultValue("0") int maxInputTokens,
            @DefaultValue("0") int maxOutputTokens,
            Long tokensPerDay,
            @DefaultValue Set<LlmRoutePolicy.Capability> capabilities,
            @DefaultValue("false") boolean disableReasoning,
            @DefaultValue("true") boolean zeroDataRetention) {

        @ConstructorBinding
        public Provider {
            model = model == null ? "" : model.strip();
            verifiedOn = verifiedOn == null ? "" : verifiedOn.strip();
            accountGroup = accountGroup == null ? "" : accountGroup.strip();
            capabilities = capabilities == null ? Set.of() : Set.copyOf(capabilities);
            if (maxInputTokens < 0 || maxOutputTokens < 0 || (tokensPerDay != null && tokensPerDay < 0)) {
                throw new IllegalArgumentException("Token limits of an LLM provider cannot be negative");
            }
        }

        public Provider(String id, String baseUrl, String model, String key, int requestsPerMinute, int requestsPerDay,
                        boolean listingTextAllowed, boolean personalDataAllowed, boolean jsonMode) {
            this(id, baseUrl, model, key, requestsPerMinute, requestsPerDay, listingTextAllowed, personalDataAllowed, jsonMode, null,
                    null, null, null, "", "", 0, 0, null, Set.of(), false, true);
        }

        public boolean usable() {
            return key != null && !key.isBlank();
        }

        /** Whether the entry is turned on, for the vendor its base URL names. */
        boolean enabledFor(LlmRoutePolicy.Vendor named) {
            return enabled != null ? enabled : named != LlmRoutePolicy.Vendor.OPENROUTER && named != LlmRoutePolicy.Vendor.NVIDIA;
        }

        @Override
        public String toString() {
            return "Provider[id=" + id + ", baseUrl=" + baseUrl + ", model=" + model + ", key=" + (usable() ? "<set>" : "<empty>")
                    + ", requestsPerMinute=" + requestsPerMinute + ", requestsPerDay=" + requestsPerDay + ", listingTextAllowed="
                    + listingTextAllowed + ", personalDataAllowed=" + personalDataAllowed + ", jsonMode=" + jsonMode + ", enabled="
                    + enabled + ", pricing=" + pricing + ", verifiedOn=" + verifiedOn + ", deployment=" + deployment + "]";
        }
    }

    public record Cache(@DefaultValue("2000") int maxEntries, @DefaultValue("24h") Duration ttl) {
    }

    /**
     * @param enabled         the trademark context judge; needs {@code listing-guard.llm.enabled}
     * @param maxPerCheck     findings sent per check; the others keep the rules' level
     * @param snippetChars    characters of the field text kept on each side of the match
     * @param maxOutputTokens tokens the answer may use (a reasoning model spends part of them thinking)
     * @param timeout         per provider
     * @param promptVersion   which prompt file the judge uses: {@code trademark-judge-2026-11} (the default, the prompt of ADR-036) or
     *                        {@code trademark-judge-2026-12} (the same question with an evidence pack, ADR-051). An unknown value
     *                        stops the start; setting the default again is the rollback
     */
    public record Judge(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("8") int maxPerCheck,
            @DefaultValue("160") int snippetChars,
            @DefaultValue("600") int maxOutputTokens,
            @DefaultValue("20s") Duration timeout,
            @DefaultValue("trademark-judge-2026-11") String promptVersion) {
    }
}
