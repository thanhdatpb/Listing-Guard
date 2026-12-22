package com.thanhdatpb.listingguard.api.workspace.look;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The search for listed objects in pictures (ADR-112).
 *
 * @param enabled      off by default; needs the pictures of listings
 * @param pollInterval how long the job waits when there is nothing to look at or the sidecar does not answer
 * @param autoStart    false only in tests, which work the job by hand
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.design-objects")
public record PictureLookProperties(@DefaultValue("false") boolean enabled,
                                    @DefaultValue("15s") Duration pollInterval,
                                    @DefaultValue("true") boolean autoStart) {
}
