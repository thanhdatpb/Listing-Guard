package com.thanhdatpb.listingguard.api.workspace.duplicates;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Near duplicates inside a client (ADR-082 §3).
 *
 * @param enabled         false (default): nothing exists, no vector is made or read; needs the workspace
 * @param threshold       the cosine similarity from which a listing is shown; model dependent and unverified (ADR-082 decision 7)
 * @param titleSimilarity the pg_trgm similarity of two titles from which they count as the same text
 * @param limit           how many listings are shown at most
 * @param batchSize       how many texts the job sends to the sidecar in one call
 * @param pollInterval    how long the job waits when nothing is left to do
 * @param autoStart       false: the job does not start by itself (a test drains it by hand)
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.duplicates")
public record DuplicateProperties(@DefaultValue("false") boolean enabled, @DefaultValue("0.78") double threshold,
                                  @DefaultValue("0.80") double titleSimilarity, @DefaultValue("5") int limit,
                                  @DefaultValue("16") int batchSize, @DefaultValue("15s") Duration pollInterval,
                                  @DefaultValue("true") boolean autoStart) {

    public DuplicateProperties {
        if (!(threshold > 0 && threshold <= 1) || !(titleSimilarity > 0 && titleSimilarity <= 1)) {
            throw new IllegalArgumentException("listing-guard.workspace.duplicates: threshold and title-similarity must be in (0, 1]");
        }
        if (limit < 1 || limit > 20 || batchSize < 1 || batchSize > 64) {
            throw new IllegalArgumentException("listing-guard.workspace.duplicates: limit must be 1 to 20 and batch-size 1 to 64");
        }
        if (pollInterval == null || pollInterval.isNegative() || pollInterval.isZero()) {
            throw new IllegalArgumentException("listing-guard.workspace.duplicates: poll-interval must be positive");
        }
    }
}
