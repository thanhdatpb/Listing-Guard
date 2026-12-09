package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Client-side DTO for {@code GET /api/v1/data-versions}. Mirrors the API response structure. */
@JsonPropertyOrder({"catalog", "bundle", "scorer"})
public record DataVersionsResult(
        @JsonInclude(JsonInclude.Include.NON_NULL) CatalogInfo catalog,
        @JsonInclude(JsonInclude.Include.NON_NULL) BundleInfo bundle,
        ScorerInfo scorer) {

    @JsonPropertyOrder({"version", "sourceName", "sourceReference", "sourceLicense", "sourceDate", "importedAt"})
    public record CatalogInfo(
            String version,
            String sourceName,
            String sourceReference,
            String sourceLicense,
            LocalDate sourceDate,
            Instant importedAt) {
    }

    @JsonPropertyOrder({"version", "catalogVersion", "createdAt", "importedAt", "manifestSha256", "sources"})
    public record BundleInfo(
            String version,
            String catalogVersion,
            Instant createdAt,
            Instant importedAt,
            String manifestSha256,
            List<BundleSourceInfo> sources) {
    }

    @JsonPropertyOrder({"sourceKey", "name", "url", "revision", "license", "retrievedAt", "sha256"})
    public record BundleSourceInfo(
            String sourceKey,
            String name,
            String url,
            String revision,
            String license,
            LocalDate retrievedAt,
            String sha256) {
    }

    @JsonPropertyOrder({"enabled", "version", "rulesetVersion"})
    public record ScorerInfo(
            boolean enabled,
            @JsonInclude(JsonInclude.Include.NON_NULL) String version,
            String rulesetVersion) {
    }
}
