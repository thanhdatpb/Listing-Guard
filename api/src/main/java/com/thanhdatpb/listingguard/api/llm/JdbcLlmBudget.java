package com.thanhdatpb.listingguard.api.llm;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Short independent transactions. A rollback of the caller cannot give back a reservation. */
final class JdbcLlmBudget {
    private static final Logger AUDIT = LoggerFactory.getLogger(LlmClient.AUDIT_LOGGER);
    enum Outcome { UNSENT, OK, TIMEOUT, CANCELLED, RATE_LIMIT, BAD_STATUS, INVALID_OUTPUT, REFUSED, TRUNCATED }
    record Attempt(Date day, UUID id, String provider, String account, List<String> tokenScopes, long reservedTokens) { }

    enum Rejection { QUOTA_REJECTED, PROVIDER_COOLDOWN, PROVIDER_MINUTE_LIMIT }

    record Reservation(Attempt attempt, Rejection rejection) { }

    /** What a reservation is for, before anything is known: the model asked, estimates and a ceiling, never measured use. */
    record Estimate(int inputTokens, int maxOutputTokens, BigDecimal usd, String model) {
        Estimate(int inputTokens, int maxOutputTokens, BigDecimal usd) {
            this(inputTokens, maxOutputTokens, usd, null);
        }
    }

    /**
     * What came of an attempt, as far as it is known; {@code accountCooldown} pauses the whole account as well. The counts of a
     * failed attempt are what the refused answer said of itself; {@code anomaly} says what was wrong with it.
     */
    record Settlement(Outcome outcome, long elapsedMillis, Integer inputTokens, Integer outputTokens, Integer reasoningTokens,
                      Integer httpStatus, BigDecimal confirmedUsd, Duration cooldown, boolean accountCooldown, String anomaly) {
        Settlement(Outcome outcome, long elapsedMillis, Integer inputTokens, Integer outputTokens, Integer reasoningTokens,
                   Integer httpStatus, BigDecimal confirmedUsd, Duration cooldown, boolean accountCooldown) {
            this(outcome, elapsedMillis, inputTokens, outputTokens, reasoningTokens, httpStatus, confirmedUsd, cooldown,
                    accountCooldown, null);
        }
    }

    private static final class Rejected extends RuntimeException {
        final Rejection reason;

        Rejected(Rejection reason) {
            this.reason = reason;
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final JdbcLlmUsageStore providerUsage;

    JdbcLlmBudget(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.providerUsage = new JdbcLlmUsageStore(jdbc);
        this.transactions = new TransactionTemplate(manager);
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transactions.setTimeout(2);
    }

    Reservation reserve(UUID tenant, String purpose, String provider, int providerLimit, int minuteLimit, int position,
                    Map<String, Integer> limits, Estimate estimate) {
        return reserve(tenant, purpose, provider, providerLimit, minuteLimit, position, limits, Map.of(), null, estimate);
    }

    /**
     * @param limits      requests a day per scope
     * @param tokenLimits reserved tokens a day per scope; a reservation takes the estimated input and the output ceiling
     * @param account     the vendor account the provider shares with others, or null
     */
    Reservation reserve(UUID tenant, String purpose, String provider, int providerLimit, int minuteLimit, int position,
                    Map<String, Integer> limits, Map<String, Long> tokenLimits, LlmClient.Account account, Estimate estimate) {
        long tokens = (long) estimate.inputTokens() + estimate.maxOutputTokens();
        if (limits.containsValue(0) || tokenLimits.values().stream().anyMatch(limit -> limit < tokens)) {
            return new Reservation(null, Rejection.QUOTA_REJECTED);
        }
        var scopes = new TreeMap<>(limits);
        tokenLimits.keySet().forEach(scope -> scopes.putIfAbsent(scope, Integer.MAX_VALUE));
        try {
            return transactions.execute(status -> {
                jdbc.execute("SET LOCAL lock_timeout = '750ms'");
                Date day = jdbc.queryForObject("SELECT (statement_timestamp() AT TIME ZONE 'UTC')::date", Date.class);
                // Every instance takes locks in the same order and rolls back all scopes if any limit rejects.
                for (var scope : scopes.entrySet()) {
                    Long tokenLimit = tokenLimits.get(scope.getKey());
                    int updated = jdbc.update("""
                            INSERT INTO llm_budget_daily (usage_day, scope, requests, tokens) VALUES (?, ?, 1, ?)
                            ON CONFLICT (usage_day, scope) DO UPDATE
                            SET requests = llm_budget_daily.requests + 1, tokens = llm_budget_daily.tokens + EXCLUDED.tokens
                            WHERE llm_budget_daily.requests < ? AND llm_budget_daily.tokens + EXCLUDED.tokens <= ?
                            """, day, scope.getKey(), tokenLimit == null ? 0 : tokens, scope.getValue(),
                            tokenLimit == null ? Long.MAX_VALUE : tokenLimit);
                    if (updated != 1) {
                        throw new Rejected(Rejection.QUOTA_REJECTED);
                    }
                }
                requireProviderReady(provider, minuteLimit, account);
                if (!providerUsage.reserve(provider, day.toLocalDate(), providerLimit)
                        || (account != null && !providerUsage.reserve(account.key(), day.toLocalDate(), account.requestsPerDay()))) {
                    throw new Rejected(Rejection.QUOTA_REJECTED);
                }
                UUID id = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO llm_attempt (usage_day, id, client_id, purpose, provider_id, route_position,
                                                 estimated_input_tokens, max_output_tokens, estimated_usd, model)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, day, id, tenant, purpose, provider, position, estimate.inputTokens(), estimate.maxOutputTokens(),
                        estimate.usd(), estimate.model());
                return new Reservation(new Attempt(day, id, provider, account == null ? null : account.key(),
                        List.copyOf(tokenLimits.keySet()), tokens), null);
            });
        } catch (Rejected rejected) {
            return new Reservation(null, rejected.reason);
        }
    }

    private void requireProviderReady(String provider, int minuteLimit, LlmClient.Account account) {
        // The account's row is locked before the provider's by every caller, so two providers of one account cannot deadlock.
        if (account != null) {
            requireNotCooling(account.key());
        }
        requireNotCooling(provider);
        if (sentLastMinute(List.of(provider)) >= minuteLimit
                || (account != null && sentLastMinute(account.members()) >= account.requestsPerMinute())) {
            throw new Rejected(Rejection.PROVIDER_MINUTE_LIMIT);
        }
    }

    private void requireNotCooling(String counter) {
        jdbc.update("INSERT INTO llm_provider_runtime (provider_id) VALUES (?) ON CONFLICT DO NOTHING", counter);
        Boolean available = jdbc.queryForObject("""
                SELECT cool_until IS NULL OR cool_until <= clock_timestamp()
                FROM llm_provider_runtime WHERE provider_id = ? FOR UPDATE
                """, Boolean.class, counter);
        if (!Boolean.TRUE.equals(available)) {
            throw new Rejected(Rejection.PROVIDER_COOLDOWN);
        }
    }

    private long sentLastMinute(List<String> providers) {
        String marks = String.join(",", Collections.nCopies(providers.size(), "?"));
        return jdbc.queryForObject("SELECT count(*) FROM llm_attempt WHERE provider_id IN (" + marks + ")"
                + " AND reserved_at > statement_timestamp() - INTERVAL '60 seconds'", Long.class, providers.toArray());
    }

    void finish(Attempt attempt, Outcome outcome, long elapsed, Integer input, Integer output, BigDecimal confirmed, Duration cooldown) {
        finish(attempt, new Settlement(outcome, elapsed, input, output, null, null, confirmed, cooldown, false));
    }

    void finish(Attempt attempt, Settlement result) {
        try {
            transactions.executeWithoutResult(status -> {
                jdbc.execute("SET LOCAL lock_timeout = '750ms'");
                int updated = jdbc.update("""
                        UPDATE llm_attempt SET outcome = ?, elapsed_ms = ?, input_tokens = ?, output_tokens = ?,
                                               reasoning_tokens = ?, http_status = ?, confirmed_usd = ?, anomaly = ?
                        WHERE usage_day = ? AND id = ? AND outcome = 'RESERVED'
                        """, result.outcome().name(), result.elapsedMillis(), result.inputTokens(), result.outputTokens(),
                        result.reasoningTokens(), result.httpStatus(), result.confirmedUsd(), result.anomaly(), attempt.day(),
                        attempt.id());
                if (updated != 1) {
                    return;
                }
                // The same lock order as a reservation: budget scopes, cool-downs, usage.
                if (result.inputTokens() != null) {
                    reconcile(attempt, result);
                }
                if (result.cooldown() != null) {
                    if (result.accountCooldown() && attempt.account() != null) {
                        cool(attempt.account(), result.cooldown());
                    }
                    cool(attempt.provider(), result.cooldown());
                }
                if (result.inputTokens() != null) {
                    providerUsage.addTokens(attempt.provider(), attempt.day().toLocalDate(), result.inputTokens(), result.outputTokens());
                }
            });
        } catch (DataAccessException | org.springframework.transaction.TransactionException failure) {
            // A failed settlement leaves the committed reservation and its usage explicitly unresolved.
            AUDIT.warn("llm_runtime outcome=SETTLEMENT_UNAVAILABLE");
        }
    }

    /**
     * Marks an attempt that got an answer the caller then refused, so the ledger does not count it as a success. Its tokens stay:
     * the answer came and was used up.
     */
    void reject(Date day, UUID id, String anomaly) {
        try {
            transactions.executeWithoutResult(status -> {
                jdbc.execute("SET LOCAL lock_timeout = '750ms'");
                jdbc.update("""
                        UPDATE llm_attempt SET outcome = 'INVALID_OUTPUT', anomaly = ?
                        WHERE usage_day = ? AND id = ? AND outcome = 'OK'
                        """, anomaly, day, id);
            });
        } catch (DataAccessException | org.springframework.transaction.TransactionException failure) {
            AUDIT.warn("llm_runtime outcome=SETTLEMENT_UNAVAILABLE");
        }
    }

    /**
     * Replaces the reserved tokens by the reported ones. Without reported usage the reservation stays, and a failed attempt never
     * gives tokens back: the report of an answer that was refused is not trusted that far.
     */
    private void reconcile(Attempt attempt, Settlement result) {
        // OpenAI-compatible APIs count reasoning inside the output tokens; a larger reasoning count shows that one does not.
        int outside = result.reasoningTokens() != null && result.reasoningTokens() > result.outputTokens()
                ? result.reasoningTokens() : 0;
        long reported = (long) result.inputTokens() + result.outputTokens() + outside - attempt.reservedTokens();
        long difference = result.outcome() == Outcome.OK ? reported : Math.max(0, reported);
        attempt.tokenScopes().stream().sorted().forEach(scope -> jdbc.update(
                "UPDATE llm_budget_daily SET tokens = GREATEST(0, tokens + ?) WHERE usage_day = ? AND scope = ?",
                difference, attempt.day(), scope));
    }

    private void cool(String counter, Duration pause) {
        jdbc.update("""
                UPDATE llm_provider_runtime
                SET cool_until = GREATEST(cool_until, clock_timestamp() + ? * INTERVAL '1 millisecond')
                WHERE provider_id = ?
                """, pause.toMillis(), counter);
    }

    void purge() {
        jdbc.update("""
                DELETE FROM llm_attempt WHERE (usage_day, id) IN (
                    SELECT usage_day, id FROM llm_attempt
                    WHERE usage_day < (statement_timestamp() AT TIME ZONE 'UTC')::date - 30
                    ORDER BY usage_day, id LIMIT 500 FOR UPDATE SKIP LOCKED
                )
                """);
        jdbc.update("""
                DELETE FROM llm_budget_daily WHERE (usage_day, scope) IN (
                    SELECT usage_day, scope FROM llm_budget_daily
                    WHERE usage_day < (statement_timestamp() AT TIME ZONE 'UTC')::date - 30
                    ORDER BY usage_day, scope LIMIT 500 FOR UPDATE SKIP LOCKED
                )
                """);
    }
}
