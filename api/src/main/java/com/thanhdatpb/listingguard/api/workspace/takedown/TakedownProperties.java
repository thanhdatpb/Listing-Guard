package com.thanhdatpb.listingguard.api.workspace.takedown;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Designs a marketplace took down and the pictures that look like them (ADR-119).
 *
 * @param enabled      off by default; needs the pictures of listings
 * @param nearDistance in how many of 64 bits two pictures may differ and still be called alike; 0 to 20
 * @param pollInterval how long the job that hashes pictures waits when there is nothing to hash
 * @param autoStart    false only in tests, which work the job by hand
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.takedowns")
public record TakedownProperties(@DefaultValue("false") boolean enabled,
                                 @DefaultValue("8") int nearDistance,
                                 @DefaultValue("15s") Duration pollInterval,
                                 @DefaultValue("true") boolean autoStart) {

    /** Above this, more pairs of different designs than copies are called alike. */
    static final int FARTHEST = 20;

    public TakedownProperties {
        if (nearDistance < 0 || nearDistance > FARTHEST) {
            throw new IllegalArgumentException("listing-guard.workspace.takedowns.near-distance must be 0 to " + FARTHEST + ".");
        }
    }
}
