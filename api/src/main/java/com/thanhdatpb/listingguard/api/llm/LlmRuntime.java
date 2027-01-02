package com.thanhdatpb.listingguard.api.llm;

import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.TransactionException;

/** Budget and admission shared by the managed LLM paths in this API process. */
public final class LlmRuntime {
    private static final int MAX_PROMPT_BYTES = 256 * 1024;
    private static final Logger AUDIT = LoggerFactory.getLogger(LlmClient.AUDIT_LOGGER);
    static final String POLICY = "policy-analysis";
    static final String POLICY_PROVIDER = "policy-analyzer";

    /** An attempt in the ledger, so that a caller that refuses its answer can say so. */
    public record Receipt(java.sql.Date day, UUID id) { }

    public record Completion(LlmClient.Endpoint endpoint, LlmResponse response, Receipt receipt) { }

    private final LlmRuntimeProperties settings;
    private final JdbcLlmBudget budget;
    private final Semaphore calls;
    private final Semaphore workers;

    LlmRuntime(LlmRuntimeProperties settings, JdbcLlmBudget budget) {
        this.settings = settings;
        this.budget = budget;
        this.calls = new Semaphore(settings.concurrency());
        this.workers = new Semaphore(settings.concurrency());
    }

    public boolean enabled() {
        return settings.enabled();
    }

    boolean manages(LlmClient.Call call) {
        return enabled() || call.contextLimit() != null;
    }

    List<LlmClient.Endpoint> route(String purpose, List<LlmClient.Endpoint> endpoints) {
        return LlmRuntimeProperties.PURPOSES.contains(purpose) ? configured(purpose, endpoints) : List.of();
    }

    /**
     * The routes configured for a purpose, in that order; every route when it has none. It holds on both paths (AI-INT04). A repair
     * round of a rewrite follows the rewrite's route unless it has its own.
     */
    List<LlmClient.Endpoint> configured(String purpose, List<LlmClient.Endpoint> endpoints) {
        List<String> order = settings.routes().get(purpose);
        if (order == null && "rewrite_repair".equals(purpose)) {
            order = settings.routes().get("rewrite_suggestion");
        }
        if (order == null) {
            return endpoints;
        }
        return order.stream().flatMap(id -> endpoints.stream().filter(endpoint -> endpoint.id().equals(id))).toList();
    }

    boolean supportsOutput(LlmClient.Endpoint endpoint, int outputTokens) {
        return outputTokens <= settings.outputLimits().getOrDefault(endpoint.id(), Integer.MAX_VALUE);
    }

    /**
     * Reserves and sends a call over the routes given, in the order of the purpose's route. The staging evaluation gives exactly
     * one (AI-INT04).
     */
    public Completion complete(LlmClient.Call call, List<LlmClient.Endpoint> eligible) {
        List<LlmClient.Endpoint> routed = route(call.purpose(), eligible).stream()
                .filter(endpoint -> supportsOutput(endpoint, call.request().maxOutputTokens())).toList();
        if (routed.isEmpty()) {
            event(call, "NO_ELIGIBLE_PROVIDER");
            throw new LlmUnavailableException(LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER);
        }
        long promptBytes = promptBytes(call.request());
        if (promptBytes > MAX_PROMPT_BYTES) {
            event(call, "INPUT_LIMIT");
            throw new LlmUnavailableException(LlmUnavailableException.Reason.PROVIDERS_FAILED);
        }
        if (!calls.tryAcquire()) {
            event(call, "BUSY");
            throw new LlmUnavailableException(LlmUnavailableException.Reason.PROVIDERS_FAILED);
        }
        try {
            return run(call, routed, promptBytes);
        } catch (DataAccessException | TransactionException e) {
            event(call, "BUDGET_UNAVAILABLE");
            throw new LlmUnavailableException(LlmUnavailableException.Reason.PROVIDERS_FAILED);
        } finally {
            calls.release();
        }
    }

    private Completion run(LlmClient.Call call, List<LlmClient.Endpoint> eligible, long promptBytes) {
        Duration timeout = call.request().timeout();
        long deadline = System.nanoTime() + (timeout.compareTo(Duration.ofSeconds(40)) > 0
                ? TimeUnit.SECONDS.toNanos(40) : timeout.toNanos());
        Map<String, Integer> limits = new HashMap<>();
        limits.put("global", settings.requestsPerDay());
        limits.put("purpose:" + call.purpose(), settings.purposeLimits().getOrDefault(call.purpose(), settings.requestsPerDay()));
        if (call.tenant() != null) {
            limits.put("tenant:" + call.tenant(), settings.tenantLimits().getOrDefault(call.tenant(), settings.requestsPerTenantDay()));
        }
        if (call.contextLimit() != null) {
            limits.put("context:" + call.tenant(), Math.max(0, call.contextLimit()));
        }
        Map<String, Long> tokenLimits = tokenLimits(call);
        int sent = 0;
        int position = 0;
        LlmException last = null;
        for (var endpoint : eligible) {
            position++;
            if (sent == settings.maxAttempts() || Thread.currentThread().isInterrupted() || deadline - System.nanoTime() <= 0) {
                break;
            }
            if (!workers.tryAcquire()) {
                event(call, "BUSY");
                throw new LlmUnavailableException(LlmUnavailableException.Reason.PROVIDERS_FAILED);
            }
            var workerOwnsPermit = new AtomicBoolean();
            try {
                var price = CustomLlmSmoke.PURPOSE.equals(call.purpose()) ? null : settings.prices().get(endpoint.id());
                var account = endpoint.limits().account();
                var routeTokens = new HashMap<>(tokenLimits);
                if (endpoint.limits().tokensPerDay() != null) {
                    routeTokens.put("provider:" + endpoint.id(), endpoint.limits().tokensPerDay());
                }
                if (account != null && account.tokensPerDay() != null) {
                    routeTokens.put(account.key(), account.tokensPerDay());
                }
                var reservation = budget.reserve(call.tenant(), call.purpose(), endpoint.id(), endpoint.requestsPerDay(),
                        endpoint.requestsPerMinute(), position, limits, routeTokens, account,
                        estimate(promptBytes, call.request().maxOutputTokens(), price, endpoint.provider().modelId()));
                if (reservation.rejection() != null) {
                    event(call, reservation.rejection().name());
                    continue;
                }
                var attempt = reservation.attempt();
                sent++;
                long started = System.nanoTime();
                try {
                    var response = exchange(call.request(), deadline, endpoint.provider(), workerOwnsPermit);
                    boolean known = response.usageKnown();
                    BigDecimal cost = price != null && price.reportsUsd() ? boundedCost(response.reportedCost()) : null;
                    settle(attempt, new JdbcLlmBudget.Settlement(JdbcLlmBudget.Outcome.OK, elapsed(started),
                            known ? response.inputTokens() : null, known ? response.outputTokens() : null,
                            response.reasoningTokens(), null, cost, null, false));
                    LlmClient.audit(call, endpoint.id(), endpoint.provider().modelId(), "OK", response.inputTokens(), response.outputTokens());
                    event(call, position > 1 ? "FALLBACK_OK" : "OK");
                    return new Completion(endpoint, response, new Receipt(attempt.day(), attempt.id()));
                } catch (LlmException failure) {
                    last = failure;
                    boolean cancelled = Thread.currentThread().isInterrupted();
                    var outcome = cancelled ? JdbcLlmBudget.Outcome.CANCELLED : JdbcLlmBudget.Outcome.valueOf(failure.kind().name());
                    boolean retry = !cancelled && retryable(failure.kind());
                    boolean dispatched = workerOwnsPermit.get();
                    Duration backoff = !retry || !dispatched ? null : pauseAfter(failure);
                    // a refused answer still used tokens: what it reported is recorded, and the reservation is never lowered
                    var usage = failure.usage();
                    boolean counted = usage != null && usage.inputTokens() != null && usage.outputTokens() != null;
                    settle(attempt, new JdbcLlmBudget.Settlement(dispatched ? outcome : JdbcLlmBudget.Outcome.UNSENT, elapsed(started),
                            counted ? usage.inputTokens() : null, counted ? usage.outputTokens() : null,
                            usage == null ? null : usage.reasoningTokens(), failure.status() > 0 ? failure.status() : null, null,
                            backoff, failure.accountWide(), usage == null ? null : usage.anomaly()));
                    if (dispatched) {
                        LlmClient.audit(call, endpoint.id(), endpoint.provider().modelId(), "FAILED:" + outcome,
                                counted ? usage.inputTokens() : 0, counted ? usage.outputTokens() : 0);
                    }
                    event(call, outcome.name());
                    if (!retry) {
                        break;
                    }
                }
            } finally {
                if (!workerOwnsPermit.get()) {
                    workers.release();
                }
            }
        }
        event(call, last == null ? "NO_ROUTE_OR_QUOTA" : last.kind().name());
        if (last != null) {
            throw last;
        }
        if (Thread.currentThread().isInterrupted() || deadline - System.nanoTime() <= 0) {
            throw new LlmException(LlmException.Kind.TIMEOUT, "LLM runtime deadline");
        }
        throw new LlmUnavailableException(LlmUnavailableException.Reason.QUOTA_EXHAUSTED);
    }

    private LlmResponse exchange(LlmRequest request, long deadline, LlmProvider provider,
                                 AtomicBoolean workerOwnsPermit) {
        long remaining = Math.min(deadline - System.nanoTime(), settings.attemptTimeout().toNanos());
        if (Thread.currentThread().isInterrupted() || remaining <= 0) {
            throw new LlmException(LlmException.Kind.TIMEOUT, "LLM runtime deadline");
        }
        long attemptDeadline = System.nanoTime() + remaining;
        var released = new AtomicBoolean();
        var task = new FutureTask<>(() -> {
            try {
                long available = attemptDeadline - System.nanoTime();
                if (available <= 0 || Thread.currentThread().isInterrupted()) {
                    throw new LlmException(LlmException.Kind.TIMEOUT, "LLM attempt deadline");
                }
                LlmResponse response = provider.complete(new LlmRequest(request.system(), request.user(), request.jsonSchema(),
                        request.maxOutputTokens(), Duration.ofNanos(available)));
                if (response == null) {
                    throw new LlmException(LlmException.Kind.INVALID_OUTPUT, "Missing LLM response");
                }
                return response;
            } finally {
                releaseWorker(released);
            }
        });
        Thread.startVirtualThread(() -> {
            try {
                task.run();
            } finally {
                releaseWorker(released);
            }
        });
        workerOwnsPermit.set(true);
        try {
            return task.get(Math.max(0, attemptDeadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw new LlmException(LlmException.Kind.TIMEOUT, "LLM attempt timed out");
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw new LlmException(LlmException.Kind.TIMEOUT, "LLM attempt cancelled");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof LlmException known) {
                throw known;
            }
            throw new LlmException(LlmException.Kind.BAD_STATUS, "LLM response unavailable");
        }
    }

    private void releaseWorker(AtomicBoolean released) {
        if (released.compareAndSet(false, true)) {
            workers.release();
        }
    }

    /** @param answered told the receipt of each answer, so the caller can record that its own check refused it */
    public LlmProvider policyProvider(UUID tenant, LlmProvider provider, int limit, Consumer<Receipt> answered) {
        var endpoint = new LlmClient.Endpoint(POLICY_PROVIDER, provider, Integer.MAX_VALUE, limit, true, false);
        return new LlmProvider() {
            @Override public String modelId() {
                return provider.modelId();
            }

            @Override public LlmResponse complete(LlmRequest request) {
                var completion = LlmRuntime.this.complete(new LlmClient.Call(POLICY, request,
                        java.util.Set.of(LlmDataClass.LISTING_TEXT), false, tenant, null), List.of(endpoint));
                answered.accept(completion.receipt());
                return completion.response();
            }
        };
    }

    /**
     * The failures that another route may be asked after. A refusal, an unusable or a cut answer is not one: asking again costs
     * again and goes around the refusal.
     */
    static boolean retryable(LlmException.Kind kind) {
        return switch (kind) {
            case RATE_LIMIT, BAD_STATUS, TIMEOUT -> true;
            default -> false;
        };
    }

    /** How long a route is left alone after a failure that another route may be asked after. */
    public Duration pauseAfter(LlmException failure) {
        return failure.retryAfter() != null ? failure.retryAfter()
                : failure.kind() == LlmException.Kind.RATE_LIMIT ? LlmClient.RATE_LIMIT_COOLDOWN : settings.failureCooldown();
    }

    /** The caller refused the answer of an attempt that arrived: the ledger counts it as a failure. */
    public void rejected(Receipt receipt, String anomaly) {
        budget.reject(receipt.day(), receipt.id(), anomaly);
    }

    /** The reserved-token limits that hold for every route of this call. */
    private Map<String, Long> tokenLimits(LlmClient.Call call) {
        Map<String, Long> limits = new HashMap<>();
        if (settings.tokensPerDay() != null) {
            limits.put("global", settings.tokensPerDay());
        }
        Long purpose = settings.purposeTokenLimits().get(call.purpose());
        if (purpose != null) {
            limits.put("purpose:" + call.purpose(), purpose);
        }
        if (call.tenant() != null) {
            Long tenant = settings.tenantTokenLimits().getOrDefault(call.tenant(), settings.tokensPerTenantDay());
            if (tenant != null) {
                limits.put("tenant:" + call.tenant(), tenant);
            }
        }
        return limits;
    }

    private static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private void settle(JdbcLlmBudget.Attempt attempt, JdbcLlmBudget.Settlement result) {
        boolean interrupted = Thread.interrupted();
        try {
            budget.finish(attempt, result);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static BigDecimal boundedCost(BigDecimal amount) {
        return amount == null || amount.signum() < 0 || amount.compareTo(BigDecimal.valueOf(1_000_000)) > 0
                ? null : amount.setScale(12, RoundingMode.HALF_UP);
    }

    private static long promptBytes(LlmRequest request) {
        long characters = (long) request.system().length() + request.user().length() + request.jsonSchema().length();
        if (characters > MAX_PROMPT_BYTES) {
            return characters;
        }
        return (long) request.system().getBytes(StandardCharsets.UTF_8).length
                + request.user().getBytes(StandardCharsets.UTF_8).length + request.jsonSchema().getBytes(StandardCharsets.UTF_8).length;
    }

    /** What reservations and route limits use: UTF-8 bytes / 4, rounded up. Not a measured count. */
    public static int estimatedInputTokens(LlmRequest request) {
        return inputTokens(promptBytes(request));
    }

    private static int inputTokens(long bytes) {
        return Math.toIntExact((bytes + 3) / 4);
    }

    private static JdbcLlmBudget.Estimate estimate(long bytes, int outputTokens, LlmRuntimeProperties.Price price, String model) {
        int inputTokens = inputTokens(bytes);
        return new JdbcLlmBudget.Estimate(inputTokens, outputTokens,
                price == null ? null : boundedCost(price.estimate(inputTokens, outputTokens)),
                model.length() > 255 ? model.substring(0, 255) : model);
    }

    private void event(LlmClient.Call call, String outcome) {
        AUDIT.info("llm_runtime purpose={} outcome={} active={} capacity={} queue=0 cache=BYPASS",
                LlmRuntimeProperties.PURPOSES.contains(call.purpose()) ? call.purpose() : "unknown", outcome, settings.concurrency() - workers.availablePermits(), settings.concurrency());
    }

    @Scheduled(initialDelayString = "PT5M", fixedDelayString = "PT5M")
    void purge() {
        budget.purge();
    }
}
