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
        TrademarkCatalogStatus catalogStatus,
        Completeness completeness,
        @JsonInclude(JsonInclude.Include.NON_NULL) String disclaimer,
        @JsonInclude(JsonInclude.Include.NON_NULL) DataVersions dataVersions,
        List<PhraseScreen> phrases,
        int totalPhrases) {

    @JsonPropertyOrder({"text", "verdict", "completeness", "fuzzySkipped", "candidates"})
    public record PhraseScreen(
            String text,
            MarkVerdict verdict,
            Completeness completeness,
            boolean fuzzySkipped,
            List<Candidate> candidates) {
    }

    @JsonPropertyOrder({"ruleId", "risk", "mark", "matchType", "sourceIds", "sourceLinks",
            "riskScore", "proposedRiskLevel", "reasons", "floorReason"})
    public record Candidate(
            String ruleId,
            RiskLevel risk,
            @JsonInclude(JsonInclude.Include.NON_NULL) String mark,
            MatchType matchType,
            List<String> sourceIds,
            List<SourceLink> sourceLinks,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer riskScore,
            @JsonInclude(JsonInclude.Include.NON_NULL) ProposedRiskLevel proposedRiskLevel,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<RiskReason> reasons,
            @JsonInclude(JsonInclude.Include.NON_NULL) String floorReason) {

    }

}
