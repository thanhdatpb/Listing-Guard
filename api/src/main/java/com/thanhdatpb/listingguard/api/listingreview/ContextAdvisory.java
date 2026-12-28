package com.thanhdatpb.listingguard.api.listingreview;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.FeedbackAddress;
import java.math.BigDecimal;
import java.util.List;

/** An optional, read-only explanation of findings already returned by the listing review. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ContextAdvisory(Status status, String promptVersion, String catalogVersion, String rulesetVersion,
                              List<Explanation> explanations, List<PolicySource> policyReading, Usage usage) {

    public enum Status { AVAILABLE, ABSTAINED, NO_FINDINGS, NOT_NEEDED, DISABLED, BUSY, BUDGET_EXHAUSTED, UNAVAILABLE, INVALID_OUTPUT }

    public enum Lens { POSSIBLE_ORDINARY_USAGE, POSSIBLE_BRAND_REFERENCE, RELATED_NAME, DESIGN_TEXT, UNCERTAIN }

    public enum Relevance { NICE_OVERLAP, NICE_NO_OVERLAP, UNKNOWN }

    public enum Gap { CATALOG_UNVERIFIED, REGISTRATION_UNVERIFIED, GOODS_SERVICES, PRODUCT, OCR, IMAGE_LOGO, POLICY, CONFLICT }

    public enum Action { CHECK_CONTEXT, VERIFY_SCOPE, CHECK_DESIGN, HUMAN_REVIEW }

    public record Explanation(FeedbackAddress finding, List<String> evidenceReferences, Lens context, String contextExplanation,
                              Relevance productRelevance, String productExplanation, boolean uncertain, List<Gap> missingEvidence,
                              Action nextAction, String recommendation, boolean humanReview) { }

    /** A source from the verified policy retrieval snapshot, for manual reading. */
    public record PolicySource(long chunkId, String url, String version, String sourceHash) { }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Usage(String model, int inputTokens, int outputTokens, long latencyMillis, BigDecimal estimatedCostUsd) { }
}
