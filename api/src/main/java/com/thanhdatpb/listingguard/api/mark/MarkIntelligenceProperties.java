package com.thanhdatpb.listingguard.api.mark;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the read-only mark intelligence endpoints ({@code /api/v1/marks/*}, ADR-093 section 6).
 *
 * @param lookupMaxSerials   live serials returned for one mark text, capped
 * @param lookupDefaultPageSize default page size of the live serials
 * @param lookupMaxPageSize   largest page size a client may ask for
 * @param screenMaxPhrases    short phrases screened in one {@code /marks/screen} call
 * @param quotaLookupUnits    quota units charged for one {@code /marks/lookup} call
 * @param quotaScreenUnits    quota units charged for one {@code /marks/screen} call
 */
@ConfigurationProperties(prefix = "listing-guard.trademark.mark-intelligence")
public record MarkIntelligenceProperties(
        @DefaultValue("50") int lookupMaxSerials,
        @DefaultValue("20") int lookupDefaultPageSize,
        @DefaultValue("100") int lookupMaxPageSize,
        @DefaultValue("25") int screenMaxPhrases,
        @DefaultValue("1") int quotaLookupUnits,
        @DefaultValue("1") int quotaScreenUnits) {

    public MarkIntelligenceProperties {
        lookupMaxSerials = Math.max(1, lookupMaxSerials);
        lookupDefaultPageSize = Math.max(1, lookupDefaultPageSize);
        lookupMaxPageSize = Math.max(lookupDefaultPageSize, lookupMaxPageSize);
        screenMaxPhrases = Math.max(1, screenMaxPhrases);
        quotaLookupUnits = Math.max(1, quotaLookupUnits);
        quotaScreenUnits = Math.max(1, quotaScreenUnits);
    }
}
