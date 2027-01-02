package com.thanhdatpb.listingguard.api.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.llm.LlmRoutePolicy.Deployment;
import com.thanhdatpb.listingguard.api.llm.LlmRoutePolicy.Pricing;
import com.thanhdatpb.listingguard.api.llm.LlmRoutePolicy.Vendor;
import com.thanhdatpb.listingguard.api.policy.PolicyAnalysisService;
import com.thanhdatpb.listingguard.api.policy.PolicyChecks;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

/** Which configured routes may be called (ADR-146): no network, no database, no key of this machine. */
class LlmRouteRegistryTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 1);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneOffset.UTC);
    private static final Set<LlmDataClass> LISTING = Set.of(LlmDataClass.LISTING_TEXT);
    private static final String VENDOR_A = "https://api.example.com/v1";
    private static final String VENDOR_B = "https://api.example.net/v1";

    private static LlmRoutePolicy.Decision decide(Pricing pricing, String verifiedOn) {
        return LlmRoutePolicy.decide(pricing, verifiedOn, null, Vendor.OTHER, "model-1", VENDOR_A, true, 180, false, TODAY);
    }

    private static MockEnvironment profiles(String... active) {
        var environment = new MockEnvironment();
        environment.setActiveProfiles(active);
        return environment;
    }

    @Test
    void freeOnlyBlocksEveryPriceItCannotRelyOn() {
        assertThat(decide(Pricing.PAID, "2027-01-01").blockedReason()).contains("paid");
        assertThat(decide(Pricing.UNVERIFIED, "2027-01-01").allowed()).isFalse();
        assertThat(decide(null, "2027-01-01").blockedReason()).contains("not declared");
        assertThat(decide(Pricing.FREE_ENDPOINT, "").allowed()).isFalse();
        assertThat(decide(Pricing.FREE_ENDPOINT, "2027-01-02").blockedReason()).contains("future");
        assertThat(decide(Pricing.FREE_ENDPOINT, "2026-07-04").blockedReason()).contains("180 days");
        var lastDay = decide(Pricing.FREE_ALLOCATION, "2026-07-05");
        assertThat(lastDay.allowedOn(TODAY)).isTrue();
        assertThat(lastDay.allowedOn(TODAY.plusDays(1))).isFalse();
        assertThatThrownBy(() -> decide(Pricing.FREE_TRIAL, "last week")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void withoutFreeOnlyThePriceIsNotAsked() {
        assertThat(LlmRoutePolicy.decide(Pricing.PAID, "", null, Vendor.OTHER, "m", VENDOR_A, false, 180, false, TODAY).allowed())
                .isTrue();
    }

    @Test
    void openRouterNeedsAFreeModelAndNeverAnAlias() {
        assertThat(openRouter("meta/llama-x", true).blockedReason()).contains(":free");
        assertThat(openRouter("meta/llama-x:free", true).allowed()).isTrue();
        assertThat(openRouter("meta/llama-x", false).allowed()).isTrue();
        for (String alias : List.of("openrouter/auto", "openrouter/free", "~openai/gpt-latest", "z-ai/glm-latest:free")) {
            assertThat(openRouter(alias, false).blockedReason()).as(alias).contains("alias");
        }
    }

    private static LlmRoutePolicy.Decision openRouter(String model, boolean freeOnly) {
        return LlmRoutePolicy.decide(Pricing.FREE_ENDPOINT, "2027-01-01", null, Vendor.OPENROUTER, model,
                "https://openrouter.ai/api/v1", freeOnly, 180, false, TODAY);
    }

    @Test
    void nvidiaNeedsTheDevProfileUnlessItIsDeclaredForProduction() {
        String base = "https://integrate.api.nvidia.com/v1";
        assertThat(LlmRoutePolicy.decide(Pricing.FREE_TRIAL, "2027-01-01", null, Vendor.NVIDIA, "nvidia/m", base, true, 180, false,
                TODAY).blockedReason()).contains("dev profile");
        assertThat(LlmRoutePolicy.decide(Pricing.FREE_TRIAL, "2027-01-01", null, Vendor.NVIDIA, "nvidia/m", base, true, 180, true,
                TODAY).allowed()).isTrue();
        assertThat(LlmRoutePolicy.decide(Pricing.FREE_TRIAL, "2027-01-01", Deployment.PRODUCTION, Vendor.NVIDIA, "nvidia/m", base,
                true, 180, false, TODAY).allowed()).isTrue();
        assertThat(LlmRoutePolicy.developmentProfile(profiles("dev"))).isTrue();
        assertThat(LlmRoutePolicy.developmentProfile(profiles("dev", "prod"))).isFalse();
        assertThat(LlmRoutePolicy.developmentProfile(profiles())).isFalse();
    }

    @Test
    void theVendorOfAKeyIsItsHost() {
        assertThat(LlmRoutePolicy.vendor(null, "https://openrouter.ai/api/v1")).isEqualTo(Vendor.OPENROUTER);
        assertThat(LlmRoutePolicy.vendor(Vendor.NVIDIA, "http://127.0.0.1:8080/v1")).isEqualTo(Vendor.NVIDIA);
        assertThat(LlmRoutePolicy.vendor(null, "https://openrouter.ai.example.org/v1")).isEqualTo(Vendor.OTHER);
        assertThatThrownBy(() -> LlmRoutePolicy.vendor(Vendor.OPENROUTER, VENDOR_A)).isInstanceOf(IllegalStateException.class);
    }

    private static LlmProperties.Provider provider(String id, String baseUrl, String model, Pricing pricing, String verifiedOn,
                                                   boolean enabled, int requestsPerDay, String key) {
        return new LlmProperties.Provider(id, baseUrl, model, key, 10, requestsPerDay, true, false, true, enabled, null, null, pricing,
                verifiedOn, "", 0, 0, null, Set.of(), false, true);
    }

    private static LlmProperties.Provider free(String id, String baseUrl, String model, int requestsPerDay) {
        return provider(id, baseUrl, model, Pricing.FREE_ENDPOINT, "2027-01-01", true, requestsPerDay, "synthetic");
    }

    private static LlmClient client(LlmProperties properties, LlmRuntimeProperties runtime, MockEnvironment environment) {
        @SuppressWarnings("unchecked")
        ObjectProvider<JdbcTemplate> jdbc = mock(ObjectProvider.class);
        when(jdbc.getObject()).thenReturn(mock(JdbcTemplate.class));
        return new LlmConfig().llmClient(properties, jdbc, CLOCK, new LlmRuntime(runtime, null), environment,
                new CustomLlmProperties(false, "", "", "", false, null, Duration.ofSeconds(5), Duration.ofSeconds(30), 30, 2));
    }

    private static LlmClient client(LlmProperties.Provider... providers) {
        var properties = new LlmProperties(true, List.of(providers), new LlmProperties.Cache(1, Duration.ofHours(1)),
                new LlmProperties.Judge(false, 8, 160, 600, Duration.ofSeconds(20), "trademark-judge-2026-11"));
        var runtime = new LlmRuntimeProperties(false, 4, 2, Duration.ofSeconds(30), Duration.ofSeconds(30), 600, 60, Map.of(), Map.of(),
                Map.of(), Map.of(), Map.of());
        return client(properties, runtime, profiles());
    }

    @Test
    void aRouteThatMayNotBeCalledIsNeverBuiltAndTheApplicationStillStarts() {
        LlmClient client = client(
                provider("paid", VENDOR_A, "m-1", Pricing.PAID, "2027-01-01", true, 10, "synthetic"),
                provider("stale", VENDOR_B, "m-1", Pricing.FREE_ENDPOINT, "2026-01-01", true, 10, "synthetic"),
                provider("off", "https://api.groq.com/openai/v1", "m-1", Pricing.FREE_ALLOCATION, "2027-01-01", false, 10, "synthetic"));

        assertThat(client.enabled()).isTrue();
        assertThat(client.canServe(LISTING)).isFalse();
        assertThat(client.usage().providers()).isEmpty();
        var call = new LlmClient.Call("test", new LlmRequest("s", "u", "{}", 10, Duration.ofSeconds(1)), LISTING);
        assertThatThrownBy(() -> client.complete(call)).isInstanceOfSatisfying(LlmUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER));
    }

    @Test
    void aKeyMustExistSomewhereAndAKeyedRouteNeedsAModel() {
        assertThatThrownBy(() -> client(provider("a", VENDOR_A, "m", Pricing.FREE_ENDPOINT, "2027-01-01", true, 10, "")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("no provider has a key");
        assertThatThrownBy(() -> client(free("a", VENDOR_A, "", 10))).hasMessageContaining("needs a model");
    }

    @Test
    void routesOfOneAccountShareItsSmallestLimit() {
        LlmClient client = client(free("one", VENDOR_A, "m-1", 50), free("two", VENDOR_A, "m-2", 20), free("three", VENDOR_B, "m-3", 5));

        assertThat(client.modelIds(LISTING)).containsExactly("one:m-1", "two:m-2", "three:m-3");
        assertThat(client.usage().limit()).as("20 for the shared account and 5 for the other").isEqualTo(25);
    }

    @Test
    void anAnalyzerAddressWithoutADeclaredFreePriceIsNeverAskedAndPolicyChecksAreOff() {
        var runner = new ApplicationContextRunner().withUserConfiguration(PolicyLlmConfig.class).withBean(Clock.class, () -> CLOCK)
                .withPropertyValues("listing-guard.analyzer.enabled=true", "listing-guard.analyzer.llm.base-url=" + VENDOR_A,
                        "listing-guard.analyzer.llm.model=model-2026-10-01", "LISTING_GUARD_ANALYZER_LLM_API_KEY=made-up");

        runner.run(context -> {
            var request = new LlmRequest("s", "u", "{}", 10, Duration.ofSeconds(1));
            assertThatThrownBy(() -> context.getBean(LlmProvider.class).complete(request))
                    .hasMessage("Policy LLM route is not allowed");
            assertThat(policyChecks(context.getBean(LlmRoutePolicy.Decision.class)).enabled()).isFalse();
        });
        runner.withPropertyValues("listing-guard.analyzer.llm.pricing=free-allocation", "listing-guard.analyzer.llm.verified-on=2026-12-31")
                .run(context -> assertThat(policyChecks(context.getBean(LlmRoutePolicy.Decision.class)).enabled()).isTrue());
    }

    @SuppressWarnings("unchecked")
    private static PolicyChecks policyChecks(LlmRoutePolicy.Decision route) {
        ObjectProvider<PolicyAnalysisService> analyzer = mock(ObjectProvider.class);
        when(analyzer.getIfAvailable()).thenReturn(mock(PolicyAnalysisService.class));
        ObjectProvider<LlmRoutePolicy.Decision> decision = mock(ObjectProvider.class);
        when(decision.getIfAvailable()).thenReturn(route);
        return new PolicyChecks(analyzer, null, null, null, mock(JdbcTemplate.class), null, null, CLOCK, 2, 10, decision);
    }

    @Test
    void theShippedConfigurationKeepsTheKnownProvidersAndLeavesTheNewOnesOff() throws IOException {
        var environment = new MockEnvironment();
        environment.setProperty("listing-guard.llm.enabled", "true");
        for (String vendor : List.of("GROQ", "CLOUDFLARE", "GEMINI", "OPENROUTER", "NVIDIA")) {
            environment.setProperty("LISTING_GUARD_LLM_" + vendor + "_KEY", "synthetic");
        }
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
                .forEach(environment.getPropertySources()::addLast);
        var binder = Binder.get(environment);
        LlmProperties llm = binder.bind("listing-guard.llm", LlmProperties.class).get();
        LlmRuntimeProperties runtime = binder.bind("listing-guard.llm.runtime", LlmRuntimeProperties.class).get();

        assertThat(llm.freeOnly()).isTrue();
        assertThat(llm.freeOnlyMaxAgeDays()).isEqualTo(180);
        assertThat(runtime.tokensPerDay()).isNull();
        assertThat(runtime.tokensPerTenantDay()).isNull();
        assertThat(llm.providers()).filteredOn(p -> p.enabledFor(LlmRoutePolicy.vendor(p.vendor(), p.baseUrl())))
                .extracting(LlmProperties.Provider::id).containsExactly("groq", "cloudflare", "gemini");
        assertThat(client(llm, runtime, profiles()).modelIds(Set.of())).containsExactly("groq:openai/gpt-oss-20b",
                "cloudflare:@cf/meta/llama-3.3-70b-instruct-fp8-fast", "gemini:gemini-2.5-flash");

        // An empty variable leaves the new vendors off.
        environment.setProperty("LISTING_GUARD_LLM_OPENROUTER_ENABLED", "");
        environment.setProperty("LISTING_GUARD_LLM_OPENROUTER_MODEL", "vendor/model-1:free");
        assertThat(client(binder.bind("listing-guard.llm", LlmProperties.class).get(), runtime, profiles()).modelIds(Set.of()))
                .doesNotContain("openrouter:vendor/model-1:free");

        environment.setProperty("LISTING_GUARD_LLM_OPENROUTER_ENABLED", "true");
        environment.setProperty("LISTING_GUARD_LLM_OPENROUTER_MODEL", "vendor/model-1:free");
        environment.setProperty("LISTING_GUARD_LLM_NVIDIA_ENABLED", "true");
        environment.setProperty("LISTING_GUARD_LLM_NVIDIA_MODEL", "nvidia/model-2");
        llm = binder.bind("listing-guard.llm", LlmProperties.class).get();
        assertThat(client(llm, runtime, profiles()).modelIds(Set.of())).contains("openrouter:vendor/model-1:free")
                .doesNotContain("nvidia:nvidia/model-2");
        assertThat(client(llm, runtime, profiles("dev")).modelIds(Set.of())).contains("nvidia:nvidia/model-2");
    }
}
