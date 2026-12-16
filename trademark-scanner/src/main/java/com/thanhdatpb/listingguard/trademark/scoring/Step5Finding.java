package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.trademark.MatchType;
import java.time.LocalDate;
import java.util.List;

/**
 * Complete finding emitted by the shadow step-5 scorer.
 *
 * <p>Unlike a legacy finding, this value is self-contained: a reviewer can identify the matched
 * record, its status/data date, both score factors, and the Vietnamese reason without joining a
 * second response. A DEAD record remains visible as a note but cannot raise the level.</p>
 */
public record Step5Finding(
        int recordId,
        MatchType matchType,
        String mark,
        String serial,
        String owner,
        List<Integer> classes,
        String status,
        @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate dataDate,
        double markSimilarity,
        double goodsRelatedness,
        double score,
        String level,
        String reason,
        boolean needsLookup) {

    public Step5Finding {
        if (matchType == null || mark == null || serial == null || owner == null || status == null
                || level == null || reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("a step-5 finding is missing required provenance");
        }
        classes = classes == null ? List.of() : List.copyOf(classes);
    }

    /** Keeps the step-5a constructor source-compatible for callers that do not use step 6 yet. */
    public Step5Finding(int recordId, MatchType matchType, String mark, String serial, String owner,
                        List<Integer> classes, String status, LocalDate dataDate, double markSimilarity,
                        double goodsRelatedness, double score, String level, String reason) {
        this(recordId, matchType, mark, serial, owner, classes, status, dataDate, markSimilarity,
                goodsRelatedness, score, level, reason, false);
    }

    public boolean noteOnly() {
        return UsptoStatusCodes.Status.DEAD.name().equals(status);
    }
}
