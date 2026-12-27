package com.thanhdatpb.listingguard.api.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The limits of a key that names its callers (ADR-145). Such a key carries the requests of a whole team, so it has a bucket of
 * its own, larger than a client's; every other key keeps the client's limit. Each person behind it has a smaller bucket too.
 * Whether limits are on at all is {@code listing-guard.rate-limit.enabled}.
 */
@ConfigurationProperties(prefix = "listing-guard.rate-limit.named-key")
public record NamedKeyLimitProperties(
        @DefaultValue("300") int requestsPerMinute,
        @DefaultValue("60") int burst,
        @DefaultValue("30") int callerRequestsPerMinute,
        @DefaultValue("15") int callerBurst) {

    public NamedKeyLimitProperties {
        if (requestsPerMinute < 1 || burst < 1 || callerRequestsPerMinute < 1 || callerBurst < 1) {
            throw new IllegalArgumentException("Every limit of listing-guard.rate-limit.named-key must be at least 1");
        }
    }
}
