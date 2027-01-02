package com.thanhdatpb.listingguard.api.llm;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What the admin overview shows about AI (AI-INT04): the configured routes and one company's figures from the runtime ledger.
 * No key, address, prompt or answer. Three reads.
 */
@Component
public class LlmDiagnostics {

    public enum State { AVAILABLE, COOLING, BLOCKED, NO_KEY, OFF }

    public record Route(String id, String model, State state) { }

    /**
     * One route's last seven days for the company.
     *
     * @param failed    every sent attempt that did not succeed, one still unsettled after two minutes included
     * @param fallbacks answers that came from a route after the first
     */
    public record Usage(String provider, String model, long ok, long failed, long timeouts, long fallbacks, long anomalies,
                        Long medianMillis, Instant lastSuccess) { }

    /**
     * @param managed    whether the managed runtime is on; off, the ledger holds only the paths that always go through it
     * @param requests   reserved today by the company, of {@code requestLimit}
     * @param tokenLimit null: no token limit, and no tokens are counted for the company
     */
    public record Report(boolean managed, List<Route> routes, List<Usage> usage, long requests, int requestLimit, long tokens,
                         Long tokenLimit) { }

    private final LlmProperties configured;
    private final LlmRuntimeProperties runtime;
    private final LlmClient client;
    private final JdbcTemplate jdbc;

    LlmDiagnostics(LlmProperties configured, LlmRuntimeProperties runtime, LlmClient client, JdbcTemplate jdbc) {
        this.configured = configured;
        this.runtime = runtime;
        this.client = client;
        this.jdbc = jdbc;
    }

    /** Empty while AI is off. */
    public Optional<Report> report(UUID clientId) {
        if (!client.enabled()) {
            return Optional.empty();
        }
        Set<String> cooling = new HashSet<>(jdbc.queryForList(
                "SELECT provider_id FROM llm_provider_runtime WHERE cool_until > clock_timestamp()", String.class));
        Map<String, LlmClient.Endpoint> callable = client.routable().stream()
                .collect(Collectors.toMap(LlmClient.Endpoint::id, Function.identity()));
        List<Route> routes = configured.providers().stream().filter(provider -> !CustomLlmProperties.ID.equals(provider.id()))
                .map(provider -> route(provider, callable.get(provider.id()), cooling)).toList();
        List<Usage> usage = jdbc.query("""
                SELECT provider_id, model,
                       count(*) FILTER (WHERE outcome = 'OK') AS ok,
                       count(*) FILTER (WHERE outcome NOT IN ('OK', 'UNSENT', 'RESERVED')
                           OR (outcome = 'RESERVED' AND reserved_at < statement_timestamp() - INTERVAL '2 minutes')) AS failed,
                       count(*) FILTER (WHERE outcome = 'TIMEOUT') AS timeouts,
                       count(*) FILTER (WHERE outcome = 'OK' AND route_position > 1) AS fallbacks,
                       count(*) FILTER (WHERE anomaly IS NOT NULL) AS anomalies,
                       percentile_disc(0.5) WITHIN GROUP (ORDER BY elapsed_ms) FILTER (WHERE outcome = 'OK') AS median,
                       max(reserved_at) FILTER (WHERE outcome = 'OK') AS last_success
                FROM llm_attempt
                WHERE client_id = ? AND usage_day > (statement_timestamp() AT TIME ZONE 'UTC')::date - 7
                GROUP BY provider_id, model
                ORDER BY provider_id, model
                LIMIT 40
                """, (row, number) -> {
            String provider = row.getString("provider_id");
            String model = row.getString("model");
            Timestamp last = row.getTimestamp("last_success");
            // the ledger holds the model id, which starts with the route's id
            return new Usage(provider, model == null ? "" : model.startsWith(provider + ":") ? model.substring(provider.length() + 1) : model,
                    row.getLong("ok"), row.getLong("failed"), row.getLong("timeouts"), row.getLong("fallbacks"),
                    row.getLong("anomalies"), row.getObject("median", Long.class), last == null ? null : last.toInstant());
        }, clientId);
        long[] today = jdbc.query("""
                SELECT requests, tokens FROM llm_budget_daily
                WHERE usage_day = (statement_timestamp() AT TIME ZONE 'UTC')::date AND scope = ?
                """, row -> row.next() ? new long[] {row.getLong(1), row.getLong(2)} : new long[2], "tenant:" + clientId);
        return Optional.of(new Report(runtime.enabled(), routes, usage, today[0],
                runtime.tenantLimits().getOrDefault(clientId, runtime.requestsPerTenantDay()), today[1],
                runtime.tenantTokenLimits().getOrDefault(clientId, runtime.tokensPerTenantDay())));
    }

    private static Route route(LlmProperties.Provider provider, LlmClient.Endpoint callable, Set<String> cooling) {
        if (callable != null) {
            var account = callable.limits().account();
            boolean paused = cooling.contains(provider.id()) || (account != null && cooling.contains(account.key()));
            return new Route(provider.id(), provider.model(), paused ? State.COOLING : State.AVAILABLE);
        }
        var vendor = LlmRoutePolicy.vendor(provider.vendor(), provider.baseUrl());
        State state = !provider.enabledFor(vendor) ? State.OFF : !provider.usable() ? State.NO_KEY : State.BLOCKED;
        return new Route(provider.id(), provider.model(), state);
    }
}
