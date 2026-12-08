package com.thanhdatpb.listingguard.api.trademark;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Shadow risk scorer feature flag and bundle selection (ADR-092, ADR-093).
 *
 * @param enabled       when false (the default), scoring does not run and responses/fingerprints stay unchanged
 * @param bundleVersion optional {@code tm_data_bundle.version} to load enriched mark/owner/famous signals from
 */
@ConfigurationProperties(prefix = "listing-guard.trademark.scorer")
public record TrademarkScorerProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String bundleVersion) {

    public TrademarkScorerProperties {
        bundleVersion = bundleVersion == null ? "" : bundleVersion.trim();
    }

    public boolean hasBundle() {
        return !bundleVersion.isEmpty();
    }
}
