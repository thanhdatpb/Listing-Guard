package com.thanhdatpb.listingguard.client.model;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * The answer of {@code GET /api/v1/data-versions}: the active catalog, bundle and scorer versions with dates and
 * sources (ADR-093 section 6).
 */
public record DataVersions(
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
