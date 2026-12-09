package com.thanhdatpb.listingguard.api.trademark.intelligence;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration for the read-only mark intelligence endpoints (ADR-093 section 5).
 *
 * @param lookupMaxSerials      maximum total live serial records returned across pages for one mark lookup
 * @param lookupDefaultPageSize default page size when {@code size} is omitted
 * @param lookupMaxPageSize     maximum allowed {@code size} query parameter
 * @param screenMaxPhrases      maximum phrases accepted in one {@code POST /api/v1/marks/screen} call
 * @param screenMaxFuzzyPhrases maximum phrases per screen call eligible for fuzzy catalog lookup
 * @param quotaLookupUnits      quota units charged per {@code GET /api/v1/marks/lookup} call (0 = free)
 * @param quotaScreenUnits      quota units charged per {@code POST /api/v1/marks/screen} call (0 = free)
 */
@ConfigurationProperties(prefix = "listing-guard.trademark.mark-intelligence")
@Validated
public record MarkIntelligenceProperties(
        @DefaultValue("50") @Min(1) int lookupMaxSerials,
        @DefaultValue("20") @Min(1) int lookupDefaultPageSize,
        @DefaultValue("100") @Min(1) @Max(500) int lookupMaxPageSize,
        @DefaultValue("25") @Min(1) @Max(500) int screenMaxPhrases,
        @DefaultValue("25") @Min(0) int screenMaxFuzzyPhrases,
        @DefaultValue("1") @Min(0) int quotaLookupUnits,
        @DefaultValue("1") @Min(0) int quotaScreenUnits) {

    public MarkIntelligenceProperties {
        lookupMaxSerials = Math.max(1, lookupMaxSerials);
        lookupDefaultPageSize = Math.max(1, lookupDefaultPageSize);
        lookupMaxPageSize = Math.max(lookupDefaultPageSize, lookupMaxPageSize);
        screenMaxPhrases = Math.max(1, screenMaxPhrases);
        screenMaxFuzzyPhrases = Math.max(0, screenMaxFuzzyPhrases);
        quotaLookupUnits = Math.max(0, quotaLookupUnits);
        quotaScreenUnits = Math.max(0, quotaScreenUnits);
    }
}
