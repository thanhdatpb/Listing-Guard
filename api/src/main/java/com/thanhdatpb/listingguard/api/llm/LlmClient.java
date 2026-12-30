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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one way the application talks to a language model (ADR-036). It walks an ordered list of providers, skips the ones that may
 * not see the data of the call or have no quota left. The managed runtime reserves each attempt before dispatch and bounds failover.
 * The caller validates the answer and treats {@link LlmUnavailableException}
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
                           boolean listingTextAllowed, boolean personalDataAllowed) {

        boolean allows(Set<LlmDataClass> data) {
            return (!data.contains(LlmDataClass.LISTING_TEXT) || listingTextAllowed)
                    && (!data.contains(LlmDataClass.PERSONALIZATION) || personalDataAllowed);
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

    /** An answer, and where it came from; {@code cached} answers cost no request. */
    public record Result(String text, String providerId, String model, int inputTokens, int outputTokens, boolean cached,
                         boolean usageKnown) {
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

    /** The model ids of the providers that may receive these kinds of data, in the order a call tries them. */
    public List<String> modelIds(Set<LlmDataClass> data) {
        return endpoints.stream().filter(endpoint -> endpoint.allows(data)).map(endpoint -> endpoint.provider().modelId()).toList();
    }

    /** Model order that contributes to a persisted analyzer fingerprint. */
    public List<String> modelIds(String purpose, Set<LlmDataClass> data, int outputTokens) {
        if (runtime == null || !runtime.enabled()) {
            return modelIds(data);
        }
        return runtime.route(purpose, endpoints.stream().filter(endpoint -> endpoint.allows(data)).toList()).stream()
                .filter(endpoint -> runtime.supportsOutput(endpoint, outputTokens))
                .map(endpoint -> endpoint.provider().modelId()).toList();
    }

    /** True when at least one provider may receive these kinds of data. */
    public boolean canServe(Set<LlmDataClass> data) {
        return enabled && endpoints.stream().anyMatch(endpoint -> endpoint.allows(data));
    }

    public Result complete(Call call) {
        if (!enabled) {
            throw new LlmUnavailableException(LlmUnavailableException.Reason.DISABLED);
        }
        List<Endpoint> eligible = endpoints.stream().filter(endpoint -> endpoint.allows(call.data())).toList();
        if (eligible.isEmpty()) {
            audit(call, "-", "-", "SKIPPED:NO_ELIGIBLE_PROVIDER", 0, 0);
            throw new LlmUnavailableException(LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER);
        }
        if (runtime != null && runtime.manages(call)) {
            try {
                var completion = runtime.complete(call, eligible);
                LlmResponse response = completion.response();
                return new Result(response.text(), completion.endpoint().id(), completion.endpoint().provider().modelId(),
                        response.inputTokens(), response.outputTokens(), false, response.usageKnown());
            } catch (LlmException e) {
                throw new LlmUnavailableException(LlmUnavailableException.Reason.PROVIDERS_FAILED);
            }
        }
        if (call.contextLimit() != null && (call.contextLimit() <= 0 || !usage.reserve("context:" + call.tenant(),
                LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC), call.contextLimit()))) {
            throw new LlmUnavailableException(LlmUnavailableException.Reason.QUOTA_EXHAUSTED);
        }
        boolean failed = false;
        for (Endpoint endpoint : eligible) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            String model = endpoint.provider().modelId();
            String key = cache != null && call.cacheable() ? LlmCache.key(model, call.request()) : null;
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
            if (!usage.reserve(endpoint.id(), day, endpoint.requestsPerDay())) {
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
                if (e.kind() == LlmException.Kind.RATE_LIMIT) {
                    coolDowns.put(endpoint.id(), now.plus(RATE_LIMIT_COOLDOWN));
                }
                audit(call, endpoint.id(), model, "FAILED:" + e.kind(), 0, 0);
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

    /** Requests sent today by each provider, and the limits. Zero everywhere when the client is off. */
    public Usage usage() {
        if (!enabled) {
            return new Usage(false, 0, 0, List.of());
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        Map<String, Long> used = usage.requestsOn(today);
        List<ProviderUsage> providers = new ArrayList<>();
        for (Endpoint endpoint : endpoints) {
            providers.add(new ProviderUsage(endpoint.id(), endpoint.provider().modelId(), used.getOrDefault(endpoint.id(), 0L),
                    endpoint.requestsPerDay()));
        }
        return new Usage(true, providers.stream().mapToLong(ProviderUsage::used).sum(),
                providers.stream().mapToLong(ProviderUsage::limit).sum(), providers);
    }

    private boolean coolingDown(Endpoint endpoint, Instant now) {
        Instant until = coolDowns.get(endpoint.id());
        return until != null && until.isAfter(now);
    }

    /** Takes a slot of the sliding minute; false when the provider already sent its limit in the last 60 seconds. */
    private boolean takeMinute(Endpoint endpoint, Instant now) {
        ArrayDeque<Instant> window = windows.computeIfAbsent(endpoint.id(), id -> new ArrayDeque<>());
        synchronized (window) {
            Instant from = now.minusSeconds(60);
            while (!window.isEmpty() && !window.peekFirst().isAfter(from)) {
                window.pollFirst();
            }
            if (window.size() >= endpoint.requestsPerMinute()) {
                return false;
            }
            window.addLast(now);
            return true;
        }
    }

    private void releaseMinute(Endpoint endpoint, Instant now) {
        ArrayDeque<Instant> window = windows.get(endpoint.id());
        if (window != null) {
            synchronized (window) {
                window.removeLastOccurrence(now);
            }
        }
    }

    /** One line per attempt of the two paths (ADR-036 item 7): who received which kinds of data, and what came of it. Never content. */
    static void audit(Call call, String provider, String model, String outcome, int inputTokens, int outputTokens) {
        audit.info("llm purpose={} provider={} model={} data={} outcome={} inputTokens={} outputTokens={}", call.purpose(), provider,
                model, call.data().stream().map(Enum::name).collect(Collectors.joining(",")), outcome, inputTokens, outputTokens);
    }
}
