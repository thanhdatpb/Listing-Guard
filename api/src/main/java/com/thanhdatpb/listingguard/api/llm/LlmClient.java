package com.thanhdatpb.listingguard.api.llm;

import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one way the application talks to a language model (ADR-036). It walks an ordered list of providers, skips the ones that may
 * not see the data of the call, may no longer be called (ADR-146) or have no quota left. The managed runtime reserves each attempt
 * before dispatch and bounds failover. The caller validates the answer and treats {@link LlmUnavailableException}
 * as "the step did not run".
 *
 * <p>Off ({@link #disabled}) it has no provider and every call throws {@code DISABLED} without a request.
 */
public final class LlmClient {

    /** Logger name of the audit lines: purpose, provider, model, data kinds, outcome, tokens. Never content. */
    public static final String AUDIT_LOGGER = "com.thanhdatpb.listingguard.audit.llm";

    static final Duration RATE_LIMIT_COOLDOWN = Duration.ofSeconds(60);

    private static final Logger audit = LoggerFactory.getLogger(AUDIT_LOGGER);

    /** A provider with its limits and the kinds of data it may receive. */
    public record Endpoint(String id, LlmProvider provider, int requestsPerMinute, int requestsPerDay,
                           boolean listingTextAllowed, boolean personalDataAllowed, Limits limits) {

        public Endpoint(String id, LlmProvider provider, int requestsPerMinute, int requestsPerDay,
                        boolean listingTextAllowed, boolean personalDataAllowed) {
            this(id, provider, requestsPerMinute, requestsPerDay, listingTextAllowed, personalDataAllowed, Limits.NONE);
        }

        boolean allows(Set<LlmDataClass> data) {
            return (!data.contains(LlmDataClass.LISTING_TEXT) || listingTextAllowed)
                    && (!data.contains(LlmDataClass.PERSONALIZATION) || personalDataAllowed);
        }

        /** The declared price is still fresh enough to call the route on that UTC day. */
        boolean current(LocalDate day) {
            return limits.freeUntil() == null || !day.isAfter(limits.freeUntil());
        }

        boolean fits(long inputTokens, int outputTokens) {
            return (limits.maxInputTokens() == 0 || inputTokens <= limits.maxInputTokens()) && fitsOutput(outputTokens);
        }

        boolean fitsOutput(int outputTokens) {
            return limits.maxOutputTokens() == 0 || outputTokens <= limits.maxOutputTokens();
        }
    }

    /**
     * What the configuration declares about a route beyond its request counts (ADR-146).
     *
     * @param account         the vendor account the route shares with other routes, or null
     * @param freeUntil       the last UTC day the route may be called in free-only mode, or null
     * @param maxInputTokens  largest estimated prompt, 0 for no limit
     * @param maxOutputTokens largest answer asked for, 0 for no limit
     * @param tokensPerDay    reserved tokens a UTC day, counted on managed calls; null for no limit
     */
    public record Limits(Account account, LocalDate freeUntil, int maxInputTokens, int maxOutputTokens, Long tokensPerDay) {
        public static final Limits NONE = new Limits(null, null, 0, 0, null);
    }

    /** Routes that spend one vendor account. Its limits hold for all of them together. */
    public record Account(String name, List<String> members, int requestsPerMinute, int requestsPerDay, Long tokensPerDay) {

        public Account {
            members = List.copyOf(members);
        }

        /** The name of the account's counters; no provider id has a colon. */
        String key() {
            return "account:" + name;
        }
    }

    /** One call: why, what is asked, and which kinds of data the prompt contains. */
    public record Call(String purpose, LlmRequest request, Set<LlmDataClass> data, boolean cacheable,
                       UUID tenant, Integer contextLimit) {
        public Call(String purpose, LlmRequest request, Set<LlmDataClass> data, boolean cacheable) {
            this(purpose, request, data, cacheable, null, null);
        }

        public Call(String purpose, LlmRequest request, Set<LlmDataClass> data) {
            this(purpose, request, data, true);
        }

        public Call {
            data = Set.copyOf(data);
            if (contextLimit != null && tenant == null) {
                throw new IllegalArgumentException("A context budget requires a tenant");
            }
        }
    }

    /** An answer, and where it came from; {@code cached} answers cost no request. {@code receipt} is its ledger row, or null. */
    public record Result(String text, String providerId, String model, int inputTokens, int outputTokens, boolean cached,
                         boolean usageKnown, LlmRuntime.Receipt receipt) {
        public Result(String text, String providerId, String model, int inputTokens, int outputTokens, boolean cached,
                      boolean usageKnown) {
            this(text, providerId, model, inputTokens, outputTokens, cached, usageKnown, null);
        }

        public Result(String text, String providerId, String model, int inputTokens, int outputTokens, boolean cached) {
            this(text, providerId, model, inputTokens, outputTokens, cached, true);
        }
    }

    public record ProviderUsage(String id, String model, long used, int limit) {
    }

    /** Requests sent today (UTC): what the home page shows. */
    public record Usage(boolean enabled, long used, long limit, List<ProviderUsage> providers) {
    }

    private final boolean enabled;
    private final List<Endpoint> endpoints;
    private final LlmUsageStore usage;
    private final LlmCache cache;
    private final Clock clock;
    private final LlmRuntime runtime;
    private final Map<String, ArrayDeque<Instant>> windows = new ConcurrentHashMap<>();
    private final Map<String, Instant> coolDowns = new ConcurrentHashMap<>();

    public LlmClient(List<Endpoint> endpoints, LlmUsageStore usage, LlmCache cache, Clock clock) {
        this(true, endpoints, usage, cache, clock, null);
    }

    LlmClient(List<Endpoint> endpoints, LlmUsageStore usage, LlmCache cache, Clock clock, LlmRuntime runtime) {
        this(true, endpoints, usage, cache, clock, runtime);
    }

    private LlmClient(boolean enabled, List<Endpoint> endpoints, LlmUsageStore usage, LlmCache cache, Clock clock, LlmRuntime runtime) {
        this.enabled = enabled;
        this.endpoints = List.copyOf(endpoints);
        this.usage = usage;
        this.cache = cache;
        this.clock = clock;
        this.runtime = runtime;
    }

    /** A client with no provider: every call is unavailable and nothing is sent. */
    public static LlmClient disabled(Clock clock) {
        return new LlmClient(false, List.of(), null, null, clock, null);
    }

    public boolean enabled() {
        return enabled;
    }

    /** The routes that may be called today, whatever data they may receive. */
    List<Endpoint> routable() {
        return callableToday().toList();
    }

    /** The model ids of the providers that may receive these kinds of data, in the order a call tries them. */
    public List<String> modelIds(Set<LlmDataClass> data) {
        return callableToday().filter(endpoint -> endpoint.allows(data)).map(endpoint -> endpoint.provider().modelId()).toList();
    }

    /** Model order that contributes to a persisted analyzer fingerprint. */
    public List<String> modelIds(String purpose, Set<LlmDataClass> data, int outputTokens) {
        List<Endpoint> allowed = callableToday().filter(endpoint -> endpoint.allows(data) && endpoint.fitsOutput(outputTokens)).toList();
        if (runtime != null) {
            allowed = runtime.configured(purpose, allowed);
            if (runtime.enabled()) {
                allowed = allowed.stream().filter(endpoint -> runtime.supportsOutput(endpoint, outputTokens)).toList();
            }
        }
        return allowed.stream().map(endpoint -> endpoint.provider().modelId()).toList();
    }

    /** True when at least one provider may receive these kinds of data. */
    public boolean canServe(Set<LlmDataClass> data) {
        return enabled && callableToday().anyMatch(endpoint -> endpoint.allows(data));
    }

    // Business fields in a prompt can still contain contact details or copied credentials.
    private static final java.util.regex.Pattern PRIVATE_TEXT = java.util.regex.Pattern.compile(
            "(?i)[a-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}@[a-z0-9-]{1,63}(?:\\.[a-z0-9-]{1,63}){1,8}"
                    + "|\\bBearer\\s+[^\\s\\\"]+|\\bsk-[a-z0-9_-]{12,}"
                    + "|\\b(?:password|api[_ -]?key|access[_ -]?token)\\s*[:=]\\s*[^\\s]+");

    public Result complete(Call call) {
        if (!enabled) {
            throw new LlmUnavailableException(LlmUnavailableException.Reason.DISABLED);
        }
        if (call.data().contains(LlmDataClass.LISTING_TEXT) && PRIVATE_TEXT.matcher(call.request().user()).find()) {
            audit(call, "-", "-", "SKIPPED:PRIVATE_TEXT", 0, 0);
            throw new LlmUnavailableException(LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER);
        }
        int estimate = LlmRuntime.estimatedInputTokens(call.request());
        List<Endpoint> eligible = callableToday().filter(endpoint -> endpoint.allows(call.data())
                && endpoint.fits(estimate, call.request().maxOutputTokens())).toList();
        if (eligible.isEmpty()) {
            audit(call, "-", "-", "SKIPPED:NO_ELIGIBLE_PROVIDER", 0, 0);
            throw new LlmUnavailableException(LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER);
        }
        if (runtime != null && runtime.manages(call)) {
            try {
                var completion = runtime.complete(call, eligible);
                LlmResponse response = completion.response();
                return new Result(response.text(), completion.endpoint().id(), completion.endpoint().provider().modelId(),
                        response.inputTokens(), response.outputTokens(), false, response.usageKnown(), completion.receipt());
            } catch (LlmException e) {
                throw new LlmUnavailableException(LlmUnavailableException.Reason.PROVIDERS_FAILED);
            }
        }
        if (runtime != null) {
            eligible = runtime.configured(call.purpose(), eligible);
            if (eligible.isEmpty()) {
                audit(call, "-", "-", "SKIPPED:NO_ELIGIBLE_PROVIDER", 0, 0);
                throw new LlmUnavailableException(LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER);
            }
        }
        if (call.contextLimit() != null && (call.contextLimit() <= 0 || !usage.reserve("context:" + call.tenant(),
                today(), call.contextLimit()))) {
            throw new LlmUnavailableException(LlmUnavailableException.Reason.QUOTA_EXHAUSTED);
        }
        boolean failed = false;
        for (Endpoint endpoint : eligible) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            String model = endpoint.provider().modelId();
            String key = cache != null && call.cacheable()
                    ? LlmCache.key(model, call.request(), call.tenant(), call.purpose(), call.data()) : null;
            Optional<String> hit = key == null ? Optional.empty() : cache.get(key);
            if (hit.isPresent()) {
                audit(call, endpoint.id(), model, "CACHE_HIT", 0, 0);
                return new Result(hit.get(), endpoint.id(), model, 0, 0, true, true);
            }
            Instant now = clock.instant();
            if (coolingDown(endpoint, now) || !takeMinute(endpoint, now)) {
                continue;
            }
            LocalDate day = LocalDate.ofInstant(now, ZoneOffset.UTC);
            if (!reserveDay(endpoint, day)) {
                releaseMinute(endpoint, now);
                continue;
            }
            try {
                LlmResponse response = endpoint.provider().complete(call.request());
                usage.addTokens(endpoint.id(), day, response.inputTokens(), response.outputTokens());
                if (key != null) {
                    cache.put(key, response.text());
                }
                audit(call, endpoint.id(), model, "OK", response.inputTokens(), response.outputTokens());
                return new Result(response.text(), endpoint.id(), model, response.inputTokens(), response.outputTokens(), false, response.usageKnown());
            } catch (LlmException e) {
                failed = true;
                coolDown(endpoint, e);
                // a refused answer still used tokens
                var spent = e.usage();
                boolean counted = spent != null && spent.inputTokens() != null && spent.outputTokens() != null;
                if (counted) {
                    usage.addTokens(endpoint.id(), day, spent.inputTokens(), spent.outputTokens());
                }
                audit(call, endpoint.id(), model, "FAILED:" + e.kind(), counted ? spent.inputTokens() : 0,
                        counted ? spent.outputTokens() : 0);
                if (!LlmRuntime.retryable(e.kind())) {
                    // a refused, cut or unusable answer is not asked again elsewhere: that costs twice and goes around the refusal
                    break;
                }
            } catch (RuntimeException e) {
                failed = true;
                audit(call, endpoint.id(), model, "FAILED:ERROR", 0, 0);
            }
        }
        LlmUnavailableException.Reason reason = failed || Thread.currentThread().isInterrupted()
                ? LlmUnavailableException.Reason.PROVIDERS_FAILED
                : LlmUnavailableException.Reason.QUOTA_EXHAUSTED;
        audit(call, "-", "-", "SKIPPED:" + reason, 0, 0);
        throw new LlmUnavailableException(reason);
    }

    /** Requests sent today by each provider that may be called, and the limits. Zero everywhere when the client is off. */
    public Usage usage() {
        if (!enabled) {
            return new Usage(false, 0, 0, List.of());
        }
        Map<String, Long> used = usage.requestsOn(today());
        List<ProviderUsage> providers = new ArrayList<>();
        Set<Account> accounts = new HashSet<>();
        long limit = 0;
        for (Endpoint endpoint : callableToday().toList()) {
            providers.add(new ProviderUsage(endpoint.id(), endpoint.provider().modelId(), used.getOrDefault(endpoint.id(), 0L),
                    endpoint.requestsPerDay()));
            // Routes of one account share its limit, which counts once.
            Account account = endpoint.limits().account();
            if (account == null) {
                limit += endpoint.requestsPerDay();
            } else if (accounts.add(account)) {
                limit += account.requestsPerDay();
            }
        }
        return new Usage(true, providers.stream().mapToLong(ProviderUsage::used).sum(), limit, providers);
    }

    private Stream<Endpoint> callableToday() {
        LocalDate today = today();
        return endpoints.stream().filter(endpoint -> endpoint.current(today));
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    /** Leaves a route alone for as long as the vendor asked, and its whole account when the refusal was about the account. */
    private void coolDown(Endpoint endpoint, LlmException failure) {
        Duration pause = failure.retryAfter() != null ? failure.retryAfter()
                : failure.kind() == LlmException.Kind.RATE_LIMIT ? RATE_LIMIT_COOLDOWN : null;
        if (pause == null) {
            return;
        }
        Instant until = clock.instant().plus(pause);
        coolDowns.merge(endpoint.id(), until, LlmClient::later);
        Account account = endpoint.limits().account();
        if (account != null && failure.accountWide()) {
            coolDowns.merge(account.key(), until, LlmClient::later);
        }
    }

    private static Instant later(Instant first, Instant second) {
        return first.isAfter(second) ? first : second;
    }

    private boolean coolingDown(Endpoint endpoint, Instant now) {
        Account account = endpoint.limits().account();
        return coolingDown(endpoint.id(), now) || (account != null && coolingDown(account.key(), now));
    }

    private boolean coolingDown(String counter, Instant now) {
        Instant until = coolDowns.get(counter);
        return until != null && until.isAfter(now);
    }

    /** Takes a slot of the sliding minute of the provider and of its account; false when either is full. */
    private boolean takeMinute(Endpoint endpoint, Instant now) {
        if (!takeMinute(endpoint.id(), endpoint.requestsPerMinute(), now)) {
            return false;
        }
        Account account = endpoint.limits().account();
        if (account != null && !takeMinute(account.key(), account.requestsPerMinute(), now)) {
            releaseMinute(endpoint.id(), now);
            return false;
        }
        return true;
    }

    private boolean takeMinute(String counter, int limit, Instant now) {
        ArrayDeque<Instant> window = windows.computeIfAbsent(counter, id -> new ArrayDeque<>());
        synchronized (window) {
            Instant from = now.minusSeconds(60);
            while (!window.isEmpty() && !window.peekFirst().isAfter(from)) {
                window.pollFirst();
            }
            if (window.size() >= limit) {
                return false;
            }
            window.addLast(now);
            return true;
        }
    }

    private void releaseMinute(Endpoint endpoint, Instant now) {
        releaseMinute(endpoint.id(), now);
        Account account = endpoint.limits().account();
        if (account != null) {
            releaseMinute(account.key(), now);
        }
    }

    private void releaseMinute(String counter, Instant now) {
        ArrayDeque<Instant> window = windows.get(counter);
        if (window != null) {
            synchronized (window) {
                window.removeLastOccurrence(now);
            }
        }
    }

    /** Takes one request of the UTC day from the provider and from its account. */
    private boolean reserveDay(Endpoint endpoint, LocalDate day) {
        Account account = endpoint.limits().account();
        // Read first, so that a used-up account does not go on using up the counters of its routes.
        if (account != null && usage.requestsOn(day).getOrDefault(account.key(), 0L) >= account.requestsPerDay()) {
            return false;
        }
        return usage.reserve(endpoint.id(), day, endpoint.requestsPerDay())
                && (account == null || usage.reserve(account.key(), day, account.requestsPerDay()));
    }

    /**
     * A model answer that the caller's schema or validator refused (ADR-146): counted by purpose, never with the answer, and marked
     * in the ledger when the answer has a row there.
     */
    public void rejected(String purpose, Result result) {
        audit.info("llm_output purpose={} outcome=SCHEMA_REJECTED", purpose);
        if (runtime != null && result.receipt() != null) {
            runtime.rejected(result.receipt(), "SCHEMA_REJECTED");
        }
    }

    /** One line per attempt of the two paths (ADR-036 item 7): who received which kinds of data, and what came of it. Never content. */
    static void audit(Call call, String provider, String model, String outcome, int inputTokens, int outputTokens) {
        audit.info("llm purpose={} provider={} model={} data={} outcome={} inputTokens={} outputTokens={}", call.purpose(), provider,
                model, call.data().stream().map(Enum::name).collect(Collectors.joining(",")), outcome, inputTokens, outputTokens);
    }
}
