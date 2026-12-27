package com.thanhdatpb.listingguard.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.web.ProblemResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limits the request rate per client, whatever key it used. Runs after {@link ApiKeyFilter}; a request without a
 * client (such as {@code /health}) is not limited. Too many requests get 429 with {@code Retry-After}.
 */
public final class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimiter limiter;
    private final RateLimiter namedKeys;
    private final RateLimiter callers;
    private final ObjectMapper mapper;

    public RateLimitFilter(RateLimiter limiter, ObjectMapper mapper) {
        this(limiter, limiter, limiter, mapper);
    }

    /**
     * @param namedKeys the limit of a key that names its callers, in place of its client's (ADR-145): many people share that key
     * @param callers   the limit of one person behind such a key, beside the key's
     */
    public RateLimitFilter(RateLimiter limiter, RateLimiter namedKeys, RateLimiter callers, ObjectMapper mapper) {
        this.limiter = limiter;
        this.namedKeys = namedKeys;
        this.callers = callers;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Object client = request.getAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE);
        if (client instanceof AuthenticatedClient authenticated) {
            String caller = (String) request.getAttribute(ApiKeyFilter.CALLER_ATTRIBUTE);
            // the person first: a person over their own limit takes nothing from the key the others share
            long waitNanos = caller == null ? 0 : callers.acquire(authenticated.id() + "/" + caller);
            if (waitNanos == 0) {
                waitNanos = authenticated.namesCaller() ? namedKeys.acquire(authenticated.id() + "/" + authenticated.keyId())
                        : limiter.acquire(authenticated.id().toString());
            }
            if (waitNanos > 0) {
                long seconds = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(waitNanos) + 1);
                response.setHeader("Retry-After", String.valueOf(seconds));
                ProblemResponses.write(request, response, mapper, HttpStatus.TOO_MANY_REQUESTS, "rate-limited",
                        "Too many requests for this " + (caller == null ? "client" : "caller") + ". Retry after " + seconds + " second(s).");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
