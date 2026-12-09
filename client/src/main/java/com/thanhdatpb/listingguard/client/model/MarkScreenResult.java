package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.List;

/** Client-side response DTO for {@code POST /api/v1/marks/screen}. Mirrors the API response structure. */
@JsonPropertyOrder({"marketplace", "rulesetVersion", "catalogVersion", "catalogStatus", "completeness",
        "disclaimer", "dataVersions", "phrases", "totalPhrases"})
public record MarkScreenResult(
        String marketplace,
        String rulesetVersion,
        @JsonInclude(JsonInclude.Include.NON_NULL) String catalogVersion,
        String catalogStatus,
        String completeness,
        @JsonInclude(JsonInclude.Include.NON_NULL) String disclaimer,
        @JsonInclude(JsonInclude.Include.NON_NULL) DataVersionsResult dataVersions,
        List<PhraseScreen> phrases,
        int totalPhrases) {

    @JsonPropertyOrder({"text", "verdict", "completeness", "fuzzySkipped", "candidates"})
    record PhraseScreen(
            String text,
            String verdict,
            String completeness,
            boolean fuzzySkipped,
            List<Candidate> candidates) {
    }

    @JsonPropertyOrder({"ruleId", "risk", "mark", "matchType", "sourceIds", "sourceLinks",
            "riskScore", "proposedRiskLevel", "reasons", "floorReason"})
    record Candidate(
            String ruleId,
            String risk,
            @JsonInclude(JsonInclude.Include.NON_NULL) String mark,
            String matchType,
            List<String> sourceIds,
            List<SourceLinkView> sourceLinks,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer riskScore,
            @JsonInclude(JsonInclude.Include.NON_NULL) String proposedRiskLevel,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<ReasonView> reasons,
            @JsonInclude(JsonInclude.Include.NON_NULL) String floorReason) {

        @JsonPropertyOrder({"code", "messageKey"})
        record ReasonView(
                String code,
                String messageKey) {
        }
    }

    @JsonPropertyOrder({"sourceId", "label", "url"})
    record SourceLinkView(
            String sourceId,
            String label,
            String url) {
    }
}
