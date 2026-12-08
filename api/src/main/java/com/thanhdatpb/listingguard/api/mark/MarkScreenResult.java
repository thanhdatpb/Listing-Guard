package com.thanhdatpb.listingguard.api.mark;

import com.thanhdatpb.listingguard.trademark.RiskLevel;
import java.util.List;
import java.util.Map;

/**
 * Result of {@code POST /api/v1/marks/screen}: up to N short phrases screened one by one, each with its candidates,
 * score and reasons (reuses the phrase screening of ADR-092 section 5). No phrase text is stored (ADR-093 section 6).
 */
public record MarkScreenResult(
        List<PhraseScreen> phrases,
        int totalPhrases) {

    public record PhraseScreen(String text, List<Candidate> candidates) {
    }

    public record Candidate(String mark, Integer riskScore, RiskLevel proposedRiskLevel,
                            List<Reason> reasons, String floorReason) {
    }

    public record Reason(String code, Map<String, String> params, String messageKey) {
    }
}
