package com.thanhdatpb.listingguard.api.workspace.asset;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * The image store of the listings (ADR-081 §1.4). Off by default.
 *
 * @param enabled          off: no bean, no path (404), the table stays empty
 * @param localDir         the folder of the local store; required while the store is on. It is not in {@code pg_dump}: back it up with the database
 * @param maxBytes         the largest image accepted (ADR-081: 10 MB); must stay below {@code spring.servlet.multipart.max-file-size}
 * @param maxPixels        the most pixels (width x height) accepted, checked from the header before any decoding (ADR-081: 25 megapixels)
 * @param maxPerListing    the most images of one listing
 * @param decodeConcurrency how many images are checked at the same time; another upload waits a moment, then is refused with a 503
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.assets")
public record AssetProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String localDir,
        @DefaultValue("10MB") DataSize maxBytes,
        @DefaultValue("25000000") long maxPixels,
        @DefaultValue("20") int maxPerListing,
        @DefaultValue("2") int decodeConcurrency) {

    public AssetProperties {
        if (maxBytes.toBytes() < 1024) {
            throw new IllegalArgumentException("listing-guard.workspace.assets.max-bytes must be at least 1KB.");
        }
        if (maxPixels < 1 || maxPerListing < 1 || decodeConcurrency < 1) {
            throw new IllegalArgumentException("listing-guard.workspace.assets: max-pixels, max-per-listing and decode-concurrency must be at least 1.");
        }
        localDir = localDir == null ? "" : localDir.strip();
    }
}
