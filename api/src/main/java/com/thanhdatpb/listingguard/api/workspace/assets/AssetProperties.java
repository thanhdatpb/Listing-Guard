package com.thanhdatpb.listingguard.api.workspace.assets;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The pictures of stored listings (ADR-081 §1.4).
 *
 * @param enabled           false (default): no picture can be added or read; needs the workspace
 * @param directory         the folder of the local store; the one-shot {@code admin} job needs it too, to purge and export what was stored
 * @param maxPerListing     the most pictures one listing keeps
 * @param concurrentUploads the most pictures being checked and written at once; more is refused as busy
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.assets")
public record AssetProperties(@DefaultValue("false") boolean enabled, @DefaultValue("") String directory,
                              @DefaultValue("20") int maxPerListing, @DefaultValue("2") int concurrentUploads) {

    public AssetProperties {
        directory = directory == null ? "" : directory.strip();
        if (maxPerListing < 1 || concurrentUploads < 1) {
            throw new IllegalArgumentException("listing-guard.workspace.assets: max-per-listing and concurrent-uploads must be at least 1");
        }
    }
}
