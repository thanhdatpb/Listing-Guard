package com.thanhdatpb.listingguard.api.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** The client on stub providers: no network, no database. */
class LlmClientTest {

    private static final String SECRET_PROMPT = "Dodger blue sweatshirt for my buyer Nguyen Van A";

    /** A provider that does what the test queued, then answers {@code {"ok":true}}. */
    private static final class Stub implements LlmProvider {
        final String model;
        final ArrayDeque<RuntimeException> failures = new ArrayDeque<>();
        int calls;

        Stub(String model) {
            this.model = model;
        }

        @Override
        public String modelId() {
            return model;
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            calls++;
            if (!failures.isEmpty()) {
                throw failures.poll();
            }
            return new LlmResponse("{\"ok\":true}", 100, 20, "stop");
        }
    }

    private static final class MemoryStore implements LlmUsageStore {
        final Map<String, Long> requests = new HashMap<>();
        final Map<String, Long> tokens = new HashMap<>();

        @Override
        public boolean reserve(String providerId, LocalDate day, int limit) {
            long used = requests.getOrDefault(providerId + day, 0L);
            if (used >= limit) {
                return false;
            }
            requests.put(providerId + day, used + 1);
            return true;
        }

        @Override
        public void addTokens(String providerId, LocalDate day, long inputTokens, long outputTokens) {
            tokens.merge(providerId, inputTokens + outputTokens, Long::sum);
        }

        @Override
        public Map<String, Long> requestsOn(LocalDate day) {
            Map<String, Long> result = new HashMap<>();
            requests.forEach((key, value) -> {
                if (key.endsWith(day.toString())) {
                    result.put(key.substring(0, key.length() - day.toString().length()), value);
                }
            });
            return result;
        }
    }

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-16T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock();
    private final MemoryStore store = new MemoryStore();
    private final ListAppender<ILoggingEvent> auditLines = new ListAppender<>();
    private final Logger auditLogger = (Logger) LoggerFactory.getLogger(LlmClient.AUDIT_LOGGER);

    @BeforeEach
    void captureAudit() {
        auditLines.start();
        auditLogger.addAppender(auditLines);
    }

    @AfterEach
    void releaseAudit() {
        auditLogger.detachAppender(auditLines);
    }

    private LlmClient.Endpoint endpoint(String id, Stub stub, int perMinute, int perDay, boolean listingText, boolean personal) {
        return new LlmClient.Endpoint(id, stub, perMinute, perDay, listingText, personal);
    }

    private LlmClient client(LlmClient.Endpoint... endpoints) {
        return new LlmClient(List.of(endpoints), store, new LlmCache(100, Duration.ofHours(1), clock), clock);
    }

    private static LlmClient.Call call(String user, LlmDataClass... data) {
        Set<LlmDataClass> kinds = data.length == 0 ? EnumSet.of(LlmDataClass.LISTING_TEXT) : EnumSet.of(data[0], data);
        return new LlmClient.Call("test", new LlmRequest("system", user, "{}", 100, Duration.ofSeconds(5)), kinds);
    }

    @Test
    void disabledClientSendsNothing() {
        LlmClient disabled = LlmClient.disabled(clock);

        assertThat(disabled.enabled()).isFalse();
        assertThatThrownBy(() -> disabled.complete(call("x"))).isInstanceOfSatisfying(LlmUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.DISABLED));
        assertThat(disabled.usage().enabled()).isFalse();
    }

    @Test
    void failsOverOnTimeoutRateLimitAndServerError() {
        for (LlmException.Kind kind : List.of(LlmException.Kind.TIMEOUT, LlmException.Kind.RATE_LIMIT,
                LlmException.Kind.BAD_STATUS)) {
            Stub first = new Stub("first:m");
            Stub second = new Stub("second:m");
            first.failures.add(new LlmException(kind, "boom"));
            LlmClient client = client(endpoint("first", first, 10, 10, true, false), endpoint("second", second, 10, 10, true, false));

            LlmClient.Result result = client.complete(call("prompt " + kind));

            assertThat(result.providerId()).as(kind.name()).isEqualTo("second");
            assertThat(first.calls).isEqualTo(1);
            assertThat(second.calls).isEqualTo(1);
        }
    }

    @Test
    void aCutRefusedOrUnusableAnswerIsNotAskedAgain() {
        for (LlmException.Kind kind : List.of(LlmException.Kind.TRUNCATED, LlmException.Kind.REFUSED,
                LlmException.Kind.INVALID_OUTPUT)) {
            Stub first = new Stub("first:m");
            Stub second = new Stub("second:m");
            first.failures.add(new LlmException(kind, "boom"));
            LlmClient client = client(endpoint("first", first, 10, 10, true, false), endpoint("second", second, 10, 10, true, false));

            assertThatThrownBy(() -> client.complete(call("prompt " + kind))).isInstanceOfSatisfying(LlmUnavailableException.class,
                    e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.PROVIDERS_FAILED));
            assertThat(second.calls).as(kind.name()).isZero();
        }
    }

    @Test
    void aPurposeRouteHoldsWithoutTheManagedRuntimeToo() {
        Stub first = new Stub("first:m");
        Stub second = new Stub("second:m");
        var routes = new LlmRuntimeProperties(false, 4, 2, Duration.ofSeconds(30), Duration.ofSeconds(30), 600, 60, Map.of(), Map.of(),
                Map.of("rewrite_suggestion", List.of("second"), "design-context", List.of("absent")), Map.of(), Map.of());
        var client = new LlmClient(List.of(endpoint("first", first, 10, 10, true, false), endpoint("second", second, 10, 10, true, false)),
                store, new LlmCache(100, Duration.ofHours(1), clock), clock, new LlmRuntime(routes, null));

        assertThat(client.complete(purposeCall("rewrite_suggestion")).providerId()).isEqualTo("second");
        assertThat(client.complete(purposeCall("rewrite_repair")).providerId()).isEqualTo("second");
        assertThat(client.complete(purposeCall("trademark_context_judge")).providerId()).isEqualTo("first");
        assertThat(client.modelIds("rewrite_repair", EnumSet.of(LlmDataClass.LISTING_TEXT), 100)).containsExactly("second:m");
        assertThatThrownBy(() -> client.complete(purposeCall("design-context"))).isInstanceOfSatisfying(LlmUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER));
    }

    private static LlmClient.Call purposeCall(String purpose) {
        return new LlmClient.Call(purpose, new LlmRequest("system", purpose, "{}", 100, Duration.ofSeconds(5)),
                EnumSet.of(LlmDataClass.LISTING_TEXT));
    }

    @Test
    void allProvidersFailingIsReportedAsFailedNotAsQuota() {
        Stub first = new Stub("first:m");
        Stub second = new Stub("second:m");
        first.failures.add(new LlmException(LlmException.Kind.TIMEOUT, "t"));
        second.failures.add(new IllegalStateException("unexpected"));
        LlmClient client = client(endpoint("first", first, 10, 10, true, false), endpoint("second", second, 10, 10, true, false));

        assertThatThrownBy(() -> client.complete(call("x"))).isInstanceOfSatisfying(LlmUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.PROVIDERS_FAILED));
    }

    @Test
    void aRateLimitedProviderIsLeftAloneForAWhile() {
        Stub first = new Stub("first:m");
        Stub second = new Stub("second:m");
        first.failures.add(new LlmException(LlmException.Kind.RATE_LIMIT, "429"));
        LlmClient client = client(endpoint("first", first, 10, 10, true, false), endpoint("second", second, 10, 10, true, false));

        client.complete(call("one"));
        client.complete(call("two"));
        assertThat(first.calls).as("cooling down: not asked again").isEqualTo(1);

        clock.now = clock.now.plusSeconds(61);
        client.complete(call("three"));
        assertThat(first.calls).isEqualTo(2);
    }

    @Test
    void theDailyLimitIsReservedBeforeTheCallAndSkipsTheStepWhenUsedUp() {
        Stub only = new Stub("only:m");
        LlmClient client = client(endpoint("only", only, 100, 2, true, false));

        client.complete(call("a"));
        client.complete(call("b"));
        assertThatThrownBy(() -> client.complete(call("c"))).isInstanceOfSatisfying(LlmUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.QUOTA_EXHAUSTED));

        assertThat(only.calls).as("no request is sent once the day is used up").isEqualTo(2);
        LlmClient.Usage usage = client.usage();
        assertThat(usage.used()).isEqualTo(2);
        assertThat(usage.limit()).isEqualTo(2);
        assertThat(store.tokens.get("only")).isEqualTo(240L);

        clock.now = clock.now.plus(Duration.ofDays(1));
        assertThat(client.complete(call("d")).text()).isEqualTo("{\"ok\":true}");
    }

    @Test
    void thePerMinuteLimitMovesOnToTheNextProviderThenFreesUp() {
        Stub first = new Stub("first:m");
        Stub second = new Stub("second:m");
        LlmClient client = client(endpoint("first", first, 1, 100, true, false), endpoint("second", second, 100, 100, true, false));

        assertThat(client.complete(call("a")).providerId()).isEqualTo("first");
        assertThat(client.complete(call("b")).providerId()).isEqualTo("second");
        clock.now = clock.now.plusSeconds(61);
        assertThat(client.complete(call("c")).providerId()).isEqualTo("first");
    }

    @Test
    void aRepeatedPromptIsAnsweredFromTheCacheWithoutARequestOrQuota() {
        Stub only = new Stub("only:m");
        LlmClient client = client(endpoint("only", only, 10, 10, true, false));

        LlmClient.Result first = client.complete(call("same prompt"));
        LlmClient.Result second = client.complete(call("same prompt"));
        LlmClient.Result other = client.complete(call("another prompt"));

        assertThat(first.cached()).isFalse();
        assertThat(second.cached()).isTrue();
        assertThat(second.text()).isEqualTo(first.text());
        assertThat(other.cached()).isFalse();
        assertThat(only.calls).isEqualTo(2);
        assertThat(client.usage().used()).isEqualTo(2);
    }

    @Test
    void theCacheIsPerModel() {
        Stub first = new Stub("first:m1");
        LlmClient before = client(endpoint("first", first, 10, 10, true, false));
        before.complete(call("p"));

        Stub changed = new Stub("first:m2");
        LlmCache shared = new LlmCache(100, Duration.ofHours(1), clock);
        assertThat(LlmCache.key("first:m1", call("p").request())).isNotEqualTo(LlmCache.key("first:m2", call("p").request()));
        assertThat(shared.get(LlmCache.key(changed.modelId(), call("p").request()))).isEmpty();
    }

    @Test
    void personalizationNeverGoesToAProviderThatIsNotAllowedToSeeIt() {
        Stub listingOnly = new Stub("listing:m");
        Stub personal = new Stub("personal:m");
        LlmClient client = client(endpoint("listing", listingOnly, 10, 10, true, false),
                endpoint("personal", personal, 10, 10, true, true));

        LlmClient.Result result = client.complete(call(SECRET_PROMPT, LlmDataClass.LISTING_TEXT, LlmDataClass.PERSONALIZATION));

        assertThat(result.providerId()).isEqualTo("personal");
        assertThat(listingOnly.calls).isZero();

        LlmClient onlyListing = client(endpoint("listing", listingOnly, 10, 10, true, false));
        assertThatThrownBy(() -> onlyListing.complete(call(SECRET_PROMPT + " 2", LlmDataClass.PERSONALIZATION)))
                .isInstanceOfSatisfying(LlmUnavailableException.class,
                        e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER));
        assertThat(listingOnly.calls).as("nothing reached the provider").isZero();
    }

    @Test
    void aProviderWithNoFlagReceivesNothing() {
        Stub stub = new Stub("closed:m");
        LlmClient client = client(endpoint("closed", stub, 10, 10, false, false));

        assertThat(client.canServe(EnumSet.of(LlmDataClass.LISTING_TEXT))).isFalse();
        assertThatThrownBy(() -> client.complete(call("x"))).isInstanceOf(LlmUnavailableException.class);
        assertThat(stub.calls).isZero();
        assertThat(client.modelIds(EnumSet.of(LlmDataClass.LISTING_TEXT))).isEmpty();
    }

    private LlmClient.Endpoint limited(String id, Stub stub, LlmClient.Account account, LocalDate freeUntil, int maxIn, int maxOut) {
        return new LlmClient.Endpoint(id, stub, 100, 100, true, false,
                new LlmClient.Limits(account, freeUntil, maxIn, maxOut, null));
    }

    @Test
    void routesOfOneAccountShareItsDayAndItsMinute() {
        var account = new LlmClient.Account("shared", List.of("a", "b"), 100, 3, null);
        Stub a = new Stub("a:m");
        Stub b = new Stub("b:m");
        LlmClient client = client(limited("a", a, account, null, 0, 0), limited("b", b, account, null, 0, 0));

        for (int i = 0; i < 3; i++) {
            client.complete(call("p" + i));
        }
        assertThatThrownBy(() -> client.complete(call("p3"))).isInstanceOfSatisfying(LlmUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.QUOTA_EXHAUSTED));
        assertThat(a.calls + b.calls).isEqualTo(3);
        assertThat(client.usage().limit()).as("the account counts once").isEqualTo(3);

        var slow = new LlmClient.Account("slow", List.of("c", "d"), 1, 100, null);
        Stub c = new Stub("c:m");
        Stub d = new Stub("d:m");
        Stub outside = new Stub("outside:m");
        LlmClient perMinute = client(limited("c", c, slow, null, 0, 0), limited("d", d, slow, null, 0, 0),
                limited("outside", outside, null, null, 0, 0));
        assertThat(perMinute.complete(call("q1")).providerId()).isEqualTo("c");
        assertThat(perMinute.complete(call("q2")).providerId()).isEqualTo("outside");
        assertThat(d.calls).isZero();
    }

    @Test
    void anAccountRefusalStopsEveryRouteOfTheAccountAndAModelFailureOnlyItsOwn() {
        var account = new LlmClient.Account("shared", List.of("a", "b"), 100, 100, null);
        Stub a = new Stub("a:m");
        Stub b = new Stub("b:m");
        Stub outside = new Stub("outside:m");
        a.failures.add(new LlmException(LlmException.Kind.BAD_STATUS, "no credit", 402, Duration.ofMinutes(10)));
        LlmClient client = client(limited("a", a, account, null, 0, 0), limited("b", b, account, null, 0, 0),
                limited("outside", outside, null, null, 0, 0));

        assertThat(client.complete(call("one")).providerId()).isEqualTo("outside");
        assertThat(client.complete(call("two")).providerId()).isEqualTo("outside");
        assertThat(b.calls).isZero();

        clock.now = clock.now.plus(Duration.ofMinutes(11));
        a.failures.add(new LlmException(LlmException.Kind.BAD_STATUS, "another model", 0, Duration.ofMinutes(10)));
        assertThat(client.complete(call("three")).providerId()).isEqualTo("b");
    }

    @Test
    void aRouteIsNotCalledAfterItsDeclaredPriceExpiresOrForAPromptOrAnswerOverItsSize() {
        Stub stale = new Stub("stale:m");
        LlmClient client = client(limited("stale", stale, null, LocalDate.of(2026, 11, 16), 0, 0));
        assertThat(client.complete(call("today")).providerId()).isEqualTo("stale");
        clock.now = clock.now.plus(Duration.ofDays(1));
        assertThat(client.canServe(EnumSet.of(LlmDataClass.LISTING_TEXT))).isFalse();
        assertThat(client.modelIds(EnumSet.of(LlmDataClass.LISTING_TEXT))).isEmpty();
        assertThatThrownBy(() -> client.complete(call("tomorrow"))).isInstanceOfSatisfying(LlmUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER));
        assertThat(stale.calls).isEqualTo(1);

        Stub small = new Stub("small:m");
        Stub large = new Stub("large:m");
        LlmClient sizes = client(limited("small", small, null, null, 50, 0), limited("shortAnswers", small, null, null, 0, 99),
                limited("large", large, null, null, 0, 0));
        assertThat(sizes.complete(call("x".repeat(400))).providerId()).as("100 output tokens asked").isEqualTo("large");
        assertThat(small.calls).isZero();
    }

    @Test
    void theAuditLinesCarryNoPromptAndNoAnswer() {
        Stub only = new Stub("only:m");
        LlmClient client = client(endpoint("only", only, 10, 10, true, false));

        client.complete(call(SECRET_PROMPT));
        client.complete(call(SECRET_PROMPT));

        assertThat(auditLines.list).hasSize(2);
        List<String> lines = auditLines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(lines.get(0)).contains("provider=only", "model=only:m", "outcome=OK", "inputTokens=100", "outputTokens=20");
        assertThat(lines.get(1)).contains("outcome=CACHE_HIT");
        assertThat(String.join("\n", lines)).doesNotContain("Dodger", "Nguyen", "true");
    }

    @Test
    void aCacheHitRequiresTheSameTenantAndPurpose() {
        Stub only = new Stub("only:m");
        LlmClient client = client(endpoint("only", only, 10, 10, true, false));
        var tenantA = java.util.UUID.randomUUID();
        var tenantB = java.util.UUID.randomUUID();
        var source = call("synthetic");
        var first = new LlmClient.Call("first", source.request(), source.data(), true, tenantA, null);
        var otherTenant = new LlmClient.Call("first", source.request(), source.data(), true, tenantB, null);
        var otherPurpose = new LlmClient.Call("second", source.request(), source.data(), true, tenantA, null);

        assertThat(client.complete(first).cached()).isFalse();
        assertThat(client.complete(first).cached()).isTrue();
        assertThat(client.complete(otherTenant).cached()).isFalse();
        assertThat(client.complete(otherPurpose).cached()).isFalse();
        assertThat(only.calls).isEqualTo(3);
    }

    @Test
    void recognizablePrivateTextStopsBeforeDispatchAndDoesNotReachTheAuditLog() {
        Stub only = new Stub("only:m");
        LlmClient client = client(endpoint("only", only, 10, 10, true, false));

        assertThatThrownBy(() -> client.complete(call("Sample mug, contact test@example.invalid")))
                .isInstanceOf(LlmUnavailableException.class);
        assertThat(only.calls).isZero();
        assertThat(auditLines.list).noneMatch(line -> line.getFormattedMessage().contains("test@example.invalid"));
    }
}
