package com.thanhdatpb.listingguard.client.model;

import java.util.List;

/**
 * The answer of {@code GET /api/v1/marks/lookup}: everything the deployment knows about one normalized mark text, without
 * storing any listing text (ADR-093 section 6).
 */
public record MarkLookupResult(
        String normalized,
        String catalogVersion,
        String bundleVersion,
        Distinctiveness distinctiveness,
        boolean disclaimer,
        FamousEntity famousEntity,
        EnforcementSummary enforcement,
        List<Serial> serials,
        int totalSerials,
        int page,
        int size,
        List<SourceLink> sourceLinks) {

    public record Distinctiveness(
            Integer liveSerialCount,
            Integer distinctOwnerCount,
            Boolean dictionaryWord,
            Double wordZipf,
            Integer charLength,
            Integer wordCount,
            String tier,
            String reason) {
    }

    public record FamousEntity(String wikidataId, String label, String kind) {
    }

    public record EnforcementSummary(Boolean available) {
    }

    public record Serial(String serialNo, Integer drawingCode, String register,
                         List<String> owners, List<Integer> classes) {
    }

    public record SourceLink(String sourceId, String label, String url) {
    }
}
