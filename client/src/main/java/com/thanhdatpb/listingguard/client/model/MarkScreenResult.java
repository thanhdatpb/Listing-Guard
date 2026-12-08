package com.thanhdatpb.listingguard.client.model;

import java.util.List;

/**
 * The answer of {@code POST /api/v1/marks/screen}: up to N short phrases screened one by one, each with its candidates,
 * score and reasons (reuses phrase screening). No phrase text is stored (ADR-093 section 6).
 */
public record MarkScreenResult(
        List<PhraseScreen> phrases,
        int totalPhrases) {

    public record PhraseScreen(String text, List<Candidate> candidates) {
    }

    public record Candidate(String mark, Integer riskScore, RiskLevel proposedRiskLevel,
                            List<Reason> reasons, String floorReason) {
    }

    public record Reason(String code, List<Object> params, String messageKey) {
    }
}
