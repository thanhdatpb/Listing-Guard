package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.List;

/** Client-side response DTO for {@code GET /api/v1/marks/lookup}. Mirrors the API response structure. */
@JsonPropertyOrder({"normalized", "catalogVersion", "bundleVersion", "distinctiveness", "disclaimer",
        "famousEntities", "serials", "totalSerials", "capped", "page", "size", "sourceLinks", "dataVersions"})
public record MarkLookupResult(
        String normalized,
        @JsonInclude(JsonInclude.Include.NON_NULL) String catalogVersion,
        @JsonInclude(JsonInclude.Include.NON_NULL) String bundleVersion,
        @JsonInclude(JsonInclude.Include.NON_NULL) Distinctiveness distinctiveness,
        boolean disclaimer,
        List<FamousEntityView> famousEntities,
        List<Serial> serials,
        int totalSerials,
        boolean capped,
        int page,
        int size,
        List<SourceLinkView> sourceLinks,
        @JsonInclude(JsonInclude.Include.NON_NULL) DataVersionsResult dataVersions) {

    @JsonPropertyOrder({"liveSerialCount", "distinctOwnerCount", "niceClassCount", "dictionaryWord", "wordZipf",
            "charLength", "wordCount", "tier", "reason"})
    record Distinctiveness(
            Integer liveSerialCount,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer distinctOwnerCount,
            Integer niceClassCount,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean dictionaryWord,
            @JsonInclude(JsonInclude.Include.NON_NULL) Double wordZipf,
            Integer charLength,
            Integer wordCount,
            String tier,
            String reason) {
    }

    @JsonPropertyOrder({"wikidataId", "label", "kind", "aliases"})
    record FamousEntityView(
            String wikidataId,
            String label,
            String kind,
            List<String> aliases) {
    }

    @JsonPropertyOrder({"serialNo", "drawingCode", "register", "owners", "classes", "hasDisclaimer",
            "oppositionCount", "cancellationCount"})
    record Serial(
            String serialNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer drawingCode,
            @JsonInclude(JsonInclude.Include.NON_NULL) String register,
            List<String> owners,
            List<Integer> classes,
            boolean hasDisclaimer,
            int oppositionCount,
            int cancellationCount) {
    }

    @JsonPropertyOrder({"sourceId", "label", "url"})
    record SourceLinkView(
            String sourceId,
            String label,
            String url) {
    }
}
