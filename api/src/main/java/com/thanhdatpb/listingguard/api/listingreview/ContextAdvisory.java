package com.thanhdatpb.listingguard.api.listingreview;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Authority;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Disposition;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Domain;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.FeedbackAddress;
import com.thanhdatpb.listingguard.trademark.MatchType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;

/** An optional, read-only explanation of findings already returned by the listing review. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ContextAdvisory(Status status, String promptVersion, String catalogVersion, String rulesetVersion,
                              List<Explanation> explanations, List<PolicySource> policyReading, Usage usage,
                              @JsonInclude(JsonInclude.Include.NON_EMPTY) List<KnowledgeAdvice> knowledgeReading) {

    public ContextAdvisory(Status status, String promptVersion, String catalogVersion, String rulesetVersion,
                           List<Explanation> explanations, List<PolicySource> policyReading, Usage usage) {
        this(status, promptVersion, catalogVersion, rulesetVersion, explanations, policyReading, usage, List.of());
    }

    public enum Status { AVAILABLE, ABSTAINED, NO_FINDINGS, NOT_NEEDED, DISABLED, BUSY, BUDGET_EXHAUSTED, UNAVAILABLE, INVALID_OUTPUT }

    public enum Lens { POSSIBLE_ORDINARY_USAGE, POSSIBLE_BRAND_REFERENCE, RELATED_NAME, DESIGN_TEXT, UNCERTAIN }

    public enum Relevance { NICE_OVERLAP, NICE_NO_OVERLAP, UNKNOWN }

    public enum Gap { CATALOG_UNVERIFIED, REGISTRATION_UNVERIFIED, GOODS_SERVICES, PRODUCT, OCR, IMAGE_LOGO, POLICY, CONFLICT }

    public enum Action { CHECK_CONTEXT, VERIFY_SCOPE, CHECK_DESIGN, HUMAN_REVIEW }

    public record Explanation(FeedbackAddress finding, List<String> evidenceReferences, Lens context, String contextExplanation,
                              Relevance productRelevance, String productExplanation, boolean uncertain, List<Gap> missingEvidence,
                              Action nextAction, String recommendation, boolean humanReview,
                              @JsonInclude(JsonInclude.Include.NON_NULL) ActionPlan actionPlan) { }

    /**
     * What a reviewer or seller can do about one finding (AI-CTX02). The server writes every sentence from the evidence of the request: no model writes or
     * chooses any of it, so it is the same when a model fails or is not asked. It holds no level, no confidence and no clearance.
     * {@code serialNumber} is there only when the served catalog confirmed the record.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionPlan(@Schema(nullable = true) String field, @Schema(nullable = true) MatchType match, @Schema(nullable = true) String mark,
                             @Schema(nullable = true) String serialNumber, String identified, String why, List<String> evidence, List<String> uncertainty,
                             String review, List<String> evidenceNeeded, String sellerOption) { }

    /** Server-authored guidance and an opaque reference for authorized source review. */
    public record KnowledgeAdvice(FeedbackAddress finding, PolicyKnowledgeStore.Status status, Topic topic, String guidance,
                                  boolean humanReview, List<KnowledgeCitation> citations) { }

    public record KnowledgeCitation(long chunkId, long documentId, int version, Domain domain, Authority authority,
                                    Disposition disposition, String sourceHash) { }

    /** A source from the verified policy retrieval snapshot, for manual reading. */
    public record PolicySource(long chunkId, String url, String version, String sourceHash) { }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Usage(String model, int inputTokens, int outputTokens, long latencyMillis, BigDecimal estimatedCostUsd) { }
}
