package com.thanhdatpb.listingguard.api.workspace.family;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The family SKU patterns, the added variations and the export of a family (ADR-070). Off by default.
 *
 * @param enabled      whether they are on; needs the families (ADR-069) and the projects (ADR-066)
 * @param maxNew       how many children one "add children" writes (a set holds a parent and 65 children)
 * @param seqAttempts  how many numbers of a set are tried before the SKUs of a pattern are given up on (each one that is taken by a listing is skipped)
 * @param zone         the time zone whose month is the month of a new set ({YYYY} {YY} {MM} of a parent pattern)
 * @param downloadKeep how long the file of a family export can be fetched again (kept in memory only, for the person who made it, and then forgotten)
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.families.variations")
public record VariationProperties(@DefaultValue("false") boolean enabled, @DefaultValue("65") int maxNew, @DefaultValue("1000") int seqAttempts,
                                  @DefaultValue("Asia/Ho_Chi_Minh") java.time.ZoneId zone, @DefaultValue("10m") Duration downloadKeep) {

    public VariationProperties {
        if (maxNew < 1 || maxNew > 500 || seqAttempts < 1 || downloadKeep.isNegative() || downloadKeep.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalStateException("listing-guard.workspace.families.variations: max-new is 1 to 500, seq-attempts at least 1 and download-keep 0 to 1 hour.");
        }
    }
}
