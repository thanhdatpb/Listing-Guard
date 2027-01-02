package com.thanhdatpb.listingguard.api.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class LlmRuntimePostgresIntegrationTest {
    private static final String CONTEXT = "listing-context";
    private static final String DESIGN = "design-context";
    private static final Set<LlmDataClass> LISTING = Set.of(LlmDataClass.LISTING_TEXT);
    private static final LlmResponse KNOWN = new LlmResponse("{}", 16, 8, "stop", new BigDecimal("0.00001"));
    private static final JdbcLlmBudget.Estimate ESTIMATE = new JdbcLlmBudget.Estimate(4, 64, null);
    private static final String TODAY = "(statement_timestamp() AT TIME ZONE 'UTC')::date";
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired LlmRuntimeProperties configured;

    @Test
    void twoInstancesAndARestartShareOneAtomicTenantBudget() throws Exception {
        UUID tenant = tenant();
        UUID other = tenant();
        String id = id();
        var sent = new AtomicInteger();
        var provider = provider(id, request -> {
            sent.incrementAndGet();
            return KNOWN;
        });
        var settings = new LlmRuntimeProperties(true, 8, 2, Duration.ofSeconds(2), Duration.ofSeconds(5), 100_000, 5,
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(id, new LlmRuntimeProperties.Price(BigDecimal.ONE, BigDecimal.ONE, true)));
        var first = client(settings, endpoint(id, provider, 500, true));
        var second = client(settings, endpoint(id, provider, 500, true));
        int requests = 96;
        long[] times = new long[requests];
        var ok = new AtomicInteger();
        var rejected = new AtomicInteger();
        var started = new CountDownLatch(1);
        long begin = System.nanoTime();
        try (var pool = Executors.newFixedThreadPool(8)) {
            var futures = java.util.stream.IntStream.range(0, requests).mapToObj(index -> pool.submit(() -> {
                started.await();
                long now = System.nanoTime();
                try {
                    LlmClient instance = index % 2 == 0 ? first : second;
                    String purpose = index % 3 == 0 ? DESIGN : CONTEXT;
                    instance.complete(call(tenant, purpose, 5, Duration.ofSeconds(5)));
                    ok.incrementAndGet();
                } catch (LlmUnavailableException e) {
                    assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.QUOTA_EXHAUSTED);
                    rejected.incrementAndGet();
                } finally {
                    times[index] = System.nanoTime() - now;
                }
                return null;
            })).toList();
            started.countDown();
            for (var future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }
        long wall = System.nanoTime() - begin;
        assertThat(ok.get()).isEqualTo(5);
        assertThat(rejected.get()).isEqualTo(requests - 5);
        assertThat(sent.get()).isEqualTo(5);
        var restarted = client(settings(8, 5), endpoint(id, provider, 500, true));
        assertQuota(restarted, call(tenant, DESIGN, 5, Duration.ofSeconds(3)));
        assertThat(restarted.complete(call(other, DESIGN, 5, Duration.ofSeconds(3))).providerId()).isEqualTo(id);
        assertThat(outcomes(tenant)).containsExactly("OK", "OK", "OK", "OK", "OK");
        assertThat(outcomes(other)).containsExactly("OK");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM llm_attempt WHERE client_id = ?
                AND usage_day = (clock_timestamp() AT TIME ZONE 'UTC')::date
                """, Integer.class, tenant)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT sum(confirmed_usd) FROM llm_attempt WHERE client_id = ?", BigDecimal.class, tenant))
                .isEqualByComparingTo("0.00005");
        assertThat(jdbc.queryForObject("SELECT sum(estimated_usd) FROM llm_attempt WHERE client_id = ?", BigDecimal.class, tenant))
                .isPositive();
        assertThat(jdbc.queryForObject("SELECT sum(max_output_tokens) FROM llm_attempt WHERE client_id = ?", Long.class, tenant))
                .isEqualTo(5 * 64L);
        assertThat(jdbc.queryForObject("SELECT min(estimated_input_tokens) FROM llm_attempt WHERE client_id = ?", Integer.class, tenant))
                .isPositive();
        assertThat(jdbc.queryForObject("SELECT sum(input_tokens) FROM llm_usage WHERE provider_id = ?", Long.class, id))
                .isEqualTo(96L);
        var metrics = jdbc.queryForList(Files.readString(Path.of("..", "scripts", "llm-runtime-metrics.sql")));
        var rows = metrics.stream().filter(row -> id.equals(row.get("provider_id"))).toList();
        assertThat(rows).isNotEmpty().allSatisfy(row -> {
            assertThat(row).doesNotContainKeys("client_id", "id");
            assertThat(row.get("p95_ms")).isNotNull();
        });
        writeBenchmark(requests, ok.get(), rejected.get(), times, wall);
    }

    @Test
    void failoverCountsBothAttemptsAndHonorsCooldownAndUnknownTokens() {
        UUID tenant = tenant();
        String primary = id();
        String backup = id();
        var calls = new AtomicInteger();
        var first = provider(primary, request -> {
            calls.incrementAndGet();
            throw new LlmException(LlmException.Kind.RATE_LIMIT, "mock rate limit");
        });
        var second = provider(backup, request -> new LlmResponse("{}", 0, 0, "stop", null, false));
        var client = client(settings(1, 3), endpoint(primary, first, 10, true), endpoint(backup, second, 10, true));

        assertThat(client.complete(call(tenant, CONTEXT, 3, Duration.ofSeconds(3))).providerId()).isEqualTo(backup);
        var restarted = client(settings(1, 3), endpoint(primary, first, 10, true), endpoint(backup, second, 10, true));
        assertThat(restarted.complete(call(tenant, DESIGN, 3, Duration.ofSeconds(3))).providerId()).isEqualTo(backup);
        assertQuota(client, call(tenant, CONTEXT, 3, Duration.ofSeconds(3)));
        assertThat(calls.get()).isEqualTo(1);
        assertThat(outcomes(tenant)).containsExactlyInAnyOrder("RATE_LIMIT", "OK", "OK");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM llm_attempt
                WHERE client_id = ? AND input_tokens IS NULL AND output_tokens IS NULL AND confirmed_usd IS NULL
                """, Integer.class, tenant)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT max(route_position) FROM llm_attempt WHERE client_id = ?", Integer.class, tenant))
                .isEqualTo(2);
    }

    @Test
    void providerQuotaRollsBackTheOtherScopesAndReservationsSurviveBusinessRollback() {
        UUID tenant = tenant();
        UUID other = tenant();
        String id = id();
        var budget = new JdbcLlmBudget(jdbc, transactions);
        var limit = Map.of("tenant:" + tenant, 1);
        var original = new TransactionTemplate(transactions);
        original.executeWithoutResult(status -> {
            assertThat(budget.reserve(other, CONTEXT, id, 1, 10, 1, Map.of(), ESTIMATE).attempt()).isNotNull();
            status.setRollbackOnly();
        });

        assertThat(budget.reserve(tenant, CONTEXT, id, 1, 10, 1, limit, ESTIMATE).rejection())
                .isEqualTo(JdbcLlmBudget.Rejection.QUOTA_REJECTED);
        assertThat(budget.reserve(tenant, CONTEXT, id, 10, 1, 1, limit, ESTIMATE).rejection())
                .isEqualTo(JdbcLlmBudget.Rejection.PROVIDER_MINUTE_LIMIT);
        assertThat(budget.reserve(tenant, CONTEXT, id(), 1, 10, 1, limit, ESTIMATE).attempt()).isNotNull();
        assertThat(outcomes(tenant)).containsExactly("RESERVED");
        assertThat(outcomes(other)).containsExactly("RESERVED");
    }

    @Test
    void routeHonorsPurposePrivacyAndModelOutputLimit() {
        UUID tenant = tenant();
        String forbidden = id();
        String small = id();
        String allowed = id();
        var calls = new AtomicInteger();
        var configuration = settings(1, 4, Map.of(CONTEXT, List.of(small, forbidden, allowed)), Map.of(small, 8), Map.of());
        var client = client(configuration, endpoint(forbidden, provider(forbidden, r -> { calls.incrementAndGet(); return KNOWN; }), 10, false),
                endpoint(small, provider(small, r -> { calls.incrementAndGet(); return KNOWN; }), 10, true),
                endpoint(allowed, provider(allowed, r -> KNOWN), 10, true));
        assertThat(client.complete(call(tenant, CONTEXT, 4, Duration.ofSeconds(3))).providerId()).isEqualTo(allowed);
        assertThat(calls.get()).isZero();
        assertThat(outcomes(tenant)).containsExactly("OK");
    }

    @Test
    void aPurposeLimitCannotBeBypassedByChangingTenantsOrProviders() {
        String purpose = "rewrite_repair";
        String first = id();
        String second = id();
        var config = settings(1, 10, Map.of(), Map.of(), Map.of(purpose, 1));
        var accepting = client(config, endpoint(first, provider(first, r -> KNOWN), 10, true));
        var otherwiseEligible = client(config, endpoint(second, provider(second, r -> KNOWN), 10, true));
        accepting.complete(call(tenant(), purpose, 10, Duration.ofSeconds(2)));
        assertQuota(otherwiseEligible, call(tenant(), purpose, 10, Duration.ofSeconds(2)));
    }

    @Test
    void deadlineDoesNotReleaseAStillRunningProviderAndCancellationCannotRefundQuota() throws Exception {
        UUID tenant = tenant();
        UUID other = tenant();
        String id = id();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var end = new CountDownLatch(1);
        var backupCalls = new AtomicInteger();
        var slow = provider(id, request -> {
            entered.countDown();
            try {
                // Simulate a transport still unwinding after receiving cancellation.
                release.await(4, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                try {
                    release.await(4, TimeUnit.SECONDS);
                } catch (InterruptedException again) {
                    Thread.currentThread().interrupt();
                }
            } finally {
                end.countDown();
            }
            return KNOWN;
        });
        var backup = provider(id(), r -> { backupCalls.incrementAndGet(); return KNOWN; });
        var client = client(settings(1, 1), endpoint(id, slow, 10, true), endpoint(backup.modelId(), backup, 10, true));
        long begin = System.nanoTime();
        try {
            assertThatThrownBy(() -> client.complete(call(tenant, CONTEXT, 1, Duration.ofMillis(450))))
                    .isInstanceOf(LlmUnavailableException.class);
            assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin)).isLessThan(2000);
            assertThatThrownBy(() -> client.complete(call(other, CONTEXT, 1, Duration.ofSeconds(2))))
                    .isInstanceOf(LlmUnavailableException.class);
            assertThat(outcomes(other)).isEmpty();
            assertThat(outcomes(tenant)).containsExactly("TIMEOUT");
            assertThat(backupCalls.get()).isZero();
        } finally {
            release.countDown();
            assertThat(end.await(5, TimeUnit.SECONDS)).isTrue();
        }
        var restarted = client(settings(1, 1), endpoint(backup.modelId(), backup, 10, true));
        assertQuota(restarted, call(tenant, DESIGN, 1, Duration.ofSeconds(2)));

        UUID cancelledTenant = tenant();
        var dispatched = new CountDownLatch(1);
        var interruptible = provider(id(), r -> {
            dispatched.countDown();
            try {
                Thread.sleep(Duration.ofSeconds(3));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return KNOWN;
        });
        var cancellable = client(settings(1, 1), endpoint(interruptible.modelId(), interruptible, 10, true));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var task = pool.submit(() -> cancellable.complete(call(cancelledTenant, CONTEXT, 1, Duration.ofSeconds(3))));
            assertThat(dispatched.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(task.cancel(true)).isTrue();
        }
        assertThat(outcomes(cancelledTenant)).containsExactly("CANCELLED");
        assertQuota(restarted, call(cancelledTenant, DESIGN, 1, Duration.ofSeconds(2)));
    }

    @Test
    void theDefaultAttemptLimitDoesNotCutTheDeadlineOfAFeature() {
        // The judge and the rewrite helper give a request 20 s and the policy analyzer 30 s.
        String id = id();
        var seen = new AtomicReference<Duration>();
        var provider = provider(id, request -> {
            seen.set(request.timeout());
            return KNOWN;
        });
        var settings = new LlmRuntimeProperties(true, 1, 2, configured.attemptTimeout(), Duration.ofSeconds(5), 100_000, 1,
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        client(settings, endpoint(id, provider, 10, true)).complete(call(tenant(), CONTEXT, 1, Duration.ofSeconds(30)));
        assertThat(seen.get()).isGreaterThan(Duration.ofSeconds(25));
    }

    @Test
    void everyDispatchedAttemptWritesTheAuditLineWithoutContent() {
        String primary = id();
        String backup = id();
        var failing = provider(primary, request -> {
            throw new LlmException(LlmException.Kind.BAD_STATUS, "mock upstream error");
        });
        var working = provider(backup, request -> KNOWN);
        var client = client(settings(1, 5), endpoint(primary, failing, 10, true), endpoint(backup, working, 10, true));
        var lines = new ListAppender<ILoggingEvent>();
        lines.start();
        var logger = (Logger) LoggerFactory.getLogger(LlmClient.AUDIT_LOGGER);
        logger.addAppender(lines);
        try {
            client.complete(call(tenant(), CONTEXT, 5, Duration.ofSeconds(5)));
        } finally {
            logger.detachAppender(lines);
        }
        var messages = lines.list.stream().map(ILoggingEvent::getFormattedMessage).filter(line -> line.startsWith("llm purpose=")).toList();
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0)).contains("purpose=" + CONTEXT, "provider=" + primary, "model=" + primary, "data=LISTING_TEXT",
                "outcome=FAILED:BAD_STATUS");
        assertThat(messages.get(1)).contains("provider=" + backup, "outcome=OK", "inputTokens=16", "outputTokens=8");
        assertThat(String.join("\n", messages)).doesNotContain("fixture");
    }

    @Test
    void theCountersOfYesterdayDoNotBlockToday() {
        UUID tenant = tenant();
        String id = id();
        var budget = new JdbcLlmBudget(jdbc, transactions);
        var limit = Map.of("tenant:" + tenant, 1);
        jdbc.update("INSERT INTO llm_budget_daily (usage_day, scope, requests) VALUES (" + TODAY + " - 1, ?, 1)", "tenant:" + tenant);
        jdbc.update("INSERT INTO llm_usage (usage_day, provider_id, requests) VALUES (" + TODAY + " - 1, ?, 1)", id);

        assertThat(budget.reserve(tenant, CONTEXT, id, 1, 10, 1, limit, ESTIMATE).attempt()).isNotNull();
        assertThat(budget.reserve(tenant, CONTEXT, id(), 1, 10, 1, limit, ESTIMATE).rejection())
                .isEqualTo(JdbcLlmBudget.Rejection.QUOTA_REJECTED);
    }

    @Test
    void theHostWideLimitHoldsAcrossTenantsAndProviders() {
        var budget = new JdbcLlmBudget(jdbc, transactions);
        int used = jdbc.queryForObject("SELECT coalesce(sum(requests), 0) FROM llm_budget_daily WHERE scope = 'global' AND usage_day = "
                + TODAY, Integer.class);
        var limit = Map.of("global", used + 1);

        assertThat(budget.reserve(tenant(), CONTEXT, id(), 10, 10, 1, limit, ESTIMATE).attempt()).isNotNull();
        assertThat(budget.reserve(tenant(), DESIGN, id(), 10, 10, 1, limit, ESTIMATE).rejection())
                .isEqualTo(JdbcLlmBudget.Rejection.QUOTA_REJECTED);
    }

    @Test
    void aSecondSettlementChangesNothing() {
        UUID tenant = tenant();
        String id = id();
        var budget = new JdbcLlmBudget(jdbc, transactions);
        var attempt = budget.reserve(tenant, CONTEXT, id, 10, 10, 1, Map.of(), ESTIMATE).attempt();

        budget.finish(attempt, JdbcLlmBudget.Outcome.OK, 5, 16, 8, null, null);
        budget.finish(attempt, JdbcLlmBudget.Outcome.BAD_STATUS, 9, 100, 100, null, Duration.ofMinutes(1));

        assertThat(outcomes(tenant)).containsExactly("OK");
        assertThat(jdbc.queryForObject("SELECT input_tokens FROM llm_usage WHERE provider_id = ?", Long.class, id)).isEqualTo(16L);
        assertThat(jdbc.queryForObject("SELECT cool_until IS NULL FROM llm_provider_runtime WHERE provider_id = ?", Boolean.class, id))
                .isTrue();
    }

    @Test
    void thePurgeKeepsThirtyDaysAndRemovesOlderRows() {
        String scope = "purge:" + id();
        String provider = id();
        for (int age : new int[] {30, 31}) {
            jdbc.update("INSERT INTO llm_budget_daily (usage_day, scope, requests) VALUES (" + TODAY + " - ?, ?, 1)", age, scope);
            jdbc.update("INSERT INTO llm_attempt (usage_day, id, purpose, provider_id, route_position, estimated_input_tokens,"
                    + " max_output_tokens) VALUES (" + TODAY + " - ?, ?, ?, ?, 1, 4, 64)", age, UUID.randomUUID(), CONTEXT, provider);
        }

        new JdbcLlmBudget(jdbc, transactions).purge();

        assertThat(jdbc.queryForList("SELECT " + TODAY + " - usage_day FROM llm_budget_daily WHERE scope = ?", Integer.class, scope))
                .containsExactly(30);
        assertThat(jdbc.queryForList("SELECT " + TODAY + " - usage_day FROM llm_attempt WHERE provider_id = ?", Integer.class, provider))
                .containsExactly(30);
    }

    @Test
    void theAttemptLimitLetsTheNextProviderAnswerWithinTheDeadline() {
        UUID tenant = tenant();
        String slow = id();
        String backup = id();
        var stuck = provider(slow, request -> {
            try {
                Thread.sleep(Duration.ofSeconds(3));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return KNOWN;
        });
        var settings = new LlmRuntimeProperties(true, 2, 2, Duration.ofMillis(200), Duration.ofSeconds(5), 100_000, 5,
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        var client = client(settings, endpoint(slow, stuck, 10, true), endpoint(backup, provider(backup, r -> KNOWN), 10, true));

        assertThat(client.complete(call(tenant, CONTEXT, 5, Duration.ofSeconds(5))).providerId()).isEqualTo(backup);
        assertThat(outcomes(tenant)).containsExactly("TIMEOUT", "OK");
    }

    @Test
    void reservedTokensAreCappedThenReplacedByWhatTheVendorCounted() {
        UUID tenant = tenant();
        String id = id();
        var budget = new JdbcLlmBudget(jdbc, transactions);
        var tokens = Map.of("tenant:" + tenant, 150L);
        var first = budget.reserve(tenant, CONTEXT, id, 10, 10, 1, Map.of(), tokens, null, ESTIMATE).attempt();
        var second = budget.reserve(tenant, CONTEXT, id, 10, 10, 1, Map.of(), tokens, null, ESTIMATE).attempt();
        assertThat(reservedTokens("tenant:" + tenant)).as("estimated input and output ceiling, twice").isEqualTo(2 * 68);
        assertThat(budget.reserve(tenant, CONTEXT, id, 10, 10, 1, Map.of(), tokens, null, ESTIMATE).rejection())
                .isEqualTo(JdbcLlmBudget.Rejection.QUOTA_REJECTED);

        // 40 reasoning tokens over 8 of output are not inside the output.
        budget.finish(first, new JdbcLlmBudget.Settlement(JdbcLlmBudget.Outcome.OK, 5, 16, 8, 40, null, null, null, false));
        budget.finish(second, new JdbcLlmBudget.Settlement(JdbcLlmBudget.Outcome.BAD_STATUS, 5, null, null, null, 503, null, null,
                false));

        assertThat(reservedTokens("tenant:" + tenant)).as("without reported usage the reservation stays").isEqualTo(16 + 8 + 40 + 68);
        assertThat(jdbc.queryForObject("SELECT reasoning_tokens FROM llm_attempt WHERE id = ?", Integer.class, first.id()))
                .isEqualTo(40);
        assertThat(jdbc.queryForObject("SELECT http_status FROM llm_attempt WHERE id = ?", Integer.class, second.id())).isEqualTo(503);
    }

    @Test
    void routesOfOneAccountShareItsDayItsMinuteAndItsCooldown() {
        UUID tenant = tenant();
        String one = id();
        String two = id();
        var budget = new JdbcLlmBudget(jdbc, transactions);
        var day = new LlmClient.Account("day-" + one, List.of(one, two), 10, 2, null);
        assertThat(budget.reserve(tenant, CONTEXT, one, 10, 10, 1, Map.of(), Map.of(), day, ESTIMATE).attempt()).isNotNull();
        assertThat(budget.reserve(tenant, CONTEXT, two, 10, 10, 1, Map.of(), Map.of(), day, ESTIMATE).attempt()).isNotNull();
        assertThat(budget.reserve(tenant, CONTEXT, two, 10, 10, 1, Map.of(), Map.of(), day, ESTIMATE).rejection())
                .isEqualTo(JdbcLlmBudget.Rejection.QUOTA_REJECTED);

        var minute = new LlmClient.Account("minute-" + one, List.of(one, two), 2, 10, null);
        assertThat(budget.reserve(tenant, CONTEXT, one, 10, 10, 1, Map.of(), Map.of(), minute, ESTIMATE).rejection())
                .isEqualTo(JdbcLlmBudget.Rejection.PROVIDER_MINUTE_LIMIT);

        String three = id();
        String four = id();
        var shared = new LlmClient.Account("cool-" + three, List.of(three, four), 10, 10, null);
        var attempt = budget.reserve(tenant, CONTEXT, three, 10, 10, 1, Map.of(), Map.of(), shared, ESTIMATE).attempt();
        budget.finish(attempt, new JdbcLlmBudget.Settlement(JdbcLlmBudget.Outcome.RATE_LIMIT, 1, null, null, null, 429, null,
                Duration.ofMinutes(1), true));
        assertThat(budget.reserve(tenant, CONTEXT, four, 10, 10, 1, Map.of(), Map.of(), shared, ESTIMATE).rejection())
                .isEqualTo(JdbcLlmBudget.Rejection.PROVIDER_COOLDOWN);
    }

    @Test
    void aTokenLimitOfTheConfigurationStopsTheCallBeforeItIsSent() {
        UUID tenant = tenant();
        String id = id();
        var calls = new AtomicInteger();
        var settings = new LlmRuntimeProperties(true, 1, 2, Duration.ofSeconds(2), Duration.ofSeconds(5), 100_000, 10, Map.of(),
                Map.of(), Map.of(), Map.of(), Map.of(), null, 80L, Map.of(), Map.of());
        var client = client(settings, endpoint(id, provider(id, r -> { calls.incrementAndGet(); return KNOWN; }), 10, true));

        client.complete(call(tenant, CONTEXT, 10, Duration.ofSeconds(3)));
        assertQuota(client, call(tenant, DESIGN, 10, Duration.ofSeconds(3)));

        assertThat(calls.get()).isEqualTo(1);
        assertThat(reservedTokens("tenant:" + tenant)).as("reported: 16 in and 8 out").isEqualTo(24);
    }

    @Test
    void aRefusedAnswerIsRecordedWithItsReportAndAFailureNeverLowersTheReservation() {
        UUID tenant = tenant();
        String id = id();
        var usage = new AtomicReference<>(new LlmException.Usage(16, 8, null, "SERVED_MODEL_MISMATCH"));
        var calls = new AtomicInteger();
        var runtime = new LlmRuntime(tokenSettings(Duration.ofSeconds(2)), new JdbcLlmBudget(jdbc, transactions));
        var refusing = endpoint(id, provider(id, r -> {
            throw new LlmException(LlmException.Kind.INVALID_OUTPUT, "mock refusal", usage.get());
        }), 10, true);
        var next = endpoint(id(), provider(id(), r -> { calls.incrementAndGet(); return KNOWN; }), 10, true);

        assertThatThrownBy(() -> runtime.complete(call(tenant, CONTEXT, 5, Duration.ofSeconds(3)), List.of(refusing, next)))
                .isInstanceOf(LlmException.class);
        assertThat(reservedTokens("tenant:" + tenant)).as("16 and 8 reported, 67 reserved: 3 estimated and 64 asked").isEqualTo(67);
        usage.set(new LlmException.Usage(16, 200, null, "OUTPUT_OVER_LIMIT"));
        assertThatThrownBy(() -> runtime.complete(call(tenant, DESIGN, 5, Duration.ofSeconds(3)), List.of(refusing, next)))
                .isInstanceOf(LlmException.class);

        assertThat(calls.get()).as("a refused answer is not asked of another route").isZero();
        assertThat(reservedTokens("tenant:" + tenant)).isEqualTo(67 + 216);
        assertThat(jdbc.queryForList("""
                SELECT outcome || ' ' || anomaly || ' ' || model || ' ' || input_tokens || '/' || output_tokens
                FROM llm_attempt WHERE client_id = ? ORDER BY reserved_at, id
                """, String.class, tenant)).containsExactly("INVALID_OUTPUT SERVED_MODEL_MISMATCH " + id + " 16/8",
                "INVALID_OUTPUT OUTPUT_OVER_LIMIT " + id + " 16/200");
    }

    @Test
    void anAnswerTheFeatureRefusesIsNoLongerASuccess() {
        UUID tenant = tenant();
        String id = id();
        var client = client(settings(1, 5), endpoint(id, provider(id, r -> KNOWN), 10, true));
        var result = client.complete(call(tenant, CONTEXT, 5, Duration.ofSeconds(3)));

        client.rejected(CONTEXT, result);
        client.rejected(CONTEXT, result);

        assertThat(jdbc.queryForList("SELECT outcome || ' ' || anomaly || ' ' || input_tokens FROM llm_attempt WHERE client_id = ?",
                String.class, tenant)).containsExactly("INVALID_OUTPUT SCHEMA_REJECTED 16");
    }

    @Test
    void aTimedOutAttemptStaysChargedWithoutUsageAndItsRouteWaits() {
        UUID tenant = tenant();
        String id = id();
        var slow = provider(id, request -> {
            try {
                Thread.sleep(Duration.ofSeconds(3));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return KNOWN;
        });
        var client = client(tokenSettings(Duration.ofMillis(200)), endpoint(id, slow, 10, true));

        assertThatThrownBy(() -> client.complete(call(tenant, CONTEXT, 5, Duration.ofSeconds(5))))
                .isInstanceOf(LlmUnavailableException.class);

        assertThat(outcomes(tenant)).containsExactly("TIMEOUT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM llm_attempt WHERE client_id = ? AND input_tokens IS NULL"
                + " AND anomaly IS NULL", Integer.class, tenant)).isEqualTo(1);
        assertThat(reservedTokens("tenant:" + tenant)).isEqualTo(67);
        assertQuota(client, call(tenant, DESIGN, 5, Duration.ofSeconds(5)));
        assertThat(outcomes(tenant)).containsExactly("TIMEOUT");
    }

    @Test
    void aRefusedKeyIsRecordedWithItsStatusAndClosesTheRoute() {
        UUID tenant = tenant();
        String id = id();
        var client = client(settings(1, 5), endpoint(id, provider(id, r -> {
            throw new LlmException(LlmException.Kind.BAD_STATUS, "mock refusal", 401, Duration.ofMinutes(10));
        }), 10, true));

        assertThatThrownBy(() -> client.complete(call(tenant, CONTEXT, 5, Duration.ofSeconds(3))))
                .isInstanceOf(LlmUnavailableException.class);
        assertQuota(client, call(tenant, DESIGN, 5, Duration.ofSeconds(3)));

        assertThat(outcomes(tenant)).containsExactly("BAD_STATUS");
        assertThat(jdbc.queryForObject("SELECT http_status FROM llm_attempt WHERE client_id = ?", Integer.class, tenant))
                .isEqualTo(401);
    }

    @Test
    void theAdminFiguresAreOneCompanysOwnFromTheLedger() {
        UUID tenant = tenant();
        String first = id();
        String second = id();
        var properties = settings(1, 5);
        var client = client(properties, endpoint(first, provider(first, r -> {
            throw new LlmException(LlmException.Kind.BAD_STATUS, "mock outage", 503, Duration.ofMinutes(10));
        }), 10, true), endpoint(second, provider(second, r -> KNOWN), 10, true));
        client.complete(call(tenant, CONTEXT, 5, Duration.ofSeconds(5)));
        client.complete(call(tenant(), DESIGN, 5, Duration.ofSeconds(5)));   // another company's request is not counted

        var configured = new LlmProperties(true, List.of(declared(first, "key"), declared(second, "key"), declared(id(), "")),
                new LlmProperties.Cache(1, Duration.ofHours(1)),
                new LlmProperties.Judge(false, 8, 160, 600, Duration.ofSeconds(20), "trademark-judge-2026-11"));
        var report = new LlmDiagnostics(configured, properties, client, jdbc).report(tenant).orElseThrow();

        assertThat(report.routes()).extracting(LlmDiagnostics.Route::state).containsExactly(LlmDiagnostics.State.COOLING,
                LlmDiagnostics.State.AVAILABLE, LlmDiagnostics.State.NO_KEY);
        assertThat(report.usage()).extracting(LlmDiagnostics.Usage::provider, LlmDiagnostics.Usage::ok, LlmDiagnostics.Usage::failed,
                        LlmDiagnostics.Usage::fallbacks, use -> use.medianMillis() != null, use -> use.lastSuccess() != null)
                .containsExactlyInAnyOrder(org.assertj.core.api.Assertions.tuple(first, 0L, 1L, 0L, false, false),
                        org.assertj.core.api.Assertions.tuple(second, 1L, 0L, 1L, true, true));
        assertThat(report.requests()).as("both attempts reserved").isEqualTo(2);
        assertThat(report.requestLimit()).isEqualTo(5);
        assertThat(report.tokenLimit()).isNull();
    }

    private static LlmProperties.Provider declared(String id, String key) {
        return new LlmProperties.Provider(id, "http://127.0.0.1:1/v1", "model", key, 10, 10, true, false, true);
    }

    private static LlmRuntimeProperties tokenSettings(Duration attemptTimeout) {
        return new LlmRuntimeProperties(true, 1, 2, attemptTimeout, Duration.ofSeconds(5), 100_000, 10, Map.of(), Map.of(),
                Map.of(), Map.of(), Map.of(), null, 10_000L, Map.of(), Map.of());
    }

    private long reservedTokens(String scope) {
        return jdbc.queryForObject("SELECT tokens FROM llm_budget_daily WHERE scope = ? AND usage_day = " + TODAY, Long.class, scope);
    }

    private static void assertQuota(LlmClient client, LlmClient.Call call) {
        assertThatThrownBy(() -> client.complete(call)).isInstanceOfSatisfying(LlmUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(LlmUnavailableException.Reason.QUOTA_EXHAUSTED));
    }

    private LlmClient client(LlmRuntimeProperties properties, LlmClient.Endpoint... endpoints) {
        Clock clock = Clock.systemUTC();
        return new LlmClient(List.of(endpoints), new JdbcLlmUsageStore(jdbc), new LlmCache(4, Duration.ofMinutes(2), clock), clock,
                new LlmRuntime(properties, new JdbcLlmBudget(jdbc, transactions)));
    }

    private static LlmRuntimeProperties settings(int workers, int tenantLimit) {
        return settings(workers, tenantLimit, Map.of(), Map.of(), Map.of());
    }

    private static LlmRuntimeProperties settings(int workers, int tenantLimit, Map<String, List<String>> routes,
                                                 Map<String, Integer> models, Map<String, Integer> purposes) {
        return new LlmRuntimeProperties(true, workers, 2, Duration.ofSeconds(2), Duration.ofSeconds(5), 100_000, tenantLimit,
                Map.of(), purposes, routes, models, Map.of());
    }

    private UUID tenant() {
        return jdbc.queryForObject("INSERT INTO client (name) VALUES (?) RETURNING id", UUID.class, id());
    }

    private static String id() {
        return "ops-" + UUID.randomUUID().toString().substring(0, 12);
    }

    private List<String> outcomes(UUID tenant) {
        return jdbc.queryForList("SELECT outcome FROM llm_attempt WHERE client_id = ? ORDER BY reserved_at, id", String.class, tenant);
    }

    private static LlmClient.Endpoint endpoint(String id, LlmProvider provider, int daily, boolean listingAllowed) {
        return new LlmClient.Endpoint(id, provider, 500, daily, listingAllowed, false);
    }

    private static LlmProvider provider(String id, Function<LlmRequest, LlmResponse> answer) {
        return new LlmProvider() {
            @Override public String modelId() { return id; }
            @Override public LlmResponse complete(LlmRequest request) { return answer.apply(request); }
        };
    }

    private static LlmClient.Call call(UUID tenant, String purpose, int limit, Duration deadline) {
        return new LlmClient.Call(purpose, new LlmRequest("fixture", "{}", "{}", 64, deadline), LISTING, true, tenant, limit);
    }

    private static void writeBenchmark(int requests, int ok, int rejected, long[] times, long wall) throws Exception {
        Arrays.sort(times);
        var output = Path.of("target", "ai-ops01", "postgres-budget.csv");
        Files.createDirectories(output.getParent());
        Files.writeString(output, String.format(Locale.ROOT, """
                scenario,instances,concurrency,requests,success,quota_rejected,p50_ms,p95_ms,wall_ms
                tenant-contention,2,8,%d,%d,%d,%.3f,%.3f,%.3f
                """, requests, ok, rejected, times[(int) Math.ceil(times.length * 0.50) - 1] / 1e6,
                times[(int) Math.ceil(times.length * 0.95) - 1] / 1e6, wall / 1e6));
    }
}
