package com.thanhdatpb.listingguard.api.mark;

import java.time.OffsetDateTime;

/**
 * Result of {@code GET /api/v1/data-versions}: the active catalog, bundle and scorer versions with dates and sources
 * (ADR-093 section 6).
 */
public record DataVersionsResult(
        Catalog catalog,
        Bundle bundle,
        Scorer scorer) {

    public record Catalog(String version, OffsetDateTime date, String source) {
    }

    public record Bundle(String version, OffsetDateTime date, String source, String sha256) {
    }

    public record Scorer(String version) {
    }
}
