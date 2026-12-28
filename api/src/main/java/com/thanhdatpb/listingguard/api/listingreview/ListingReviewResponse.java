package com.thanhdatpb.listingguard.api.listingreview;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.trademark.Completeness;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The short answer of a review (ADR-145): one level, what was not checked and at most five causes. */
public record ListingReviewResponse(
        UUID reviewId,
        Level level,
        @Schema(example = "Nên xem") String levelLabel,
        @Schema(description = "INCOMPLETE when a check could not run in full; the level is then never OK.") Completeness completeness,
        List<NotChecked> notChecked,
        List<Cause> causes,
        @Schema(description = "How many further causes there are than the ones listed.") int omittedCauses,
        @Schema(nullable = true, description = "The day of the trademark data compared with; null without a catalog.") LocalDate catalogDate,
        String listingRulesVersion,
        @Schema(nullable = true) String trademarkRulesVersion,
        String disclaimer,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "Advisory context requested with explain_context.")
        ContextAdvisory advisory) {

    /** The worst first. {@code NOW} fix now, {@code WATCH} look at it, {@code OK} nothing found by a full check. */
    public enum Level { NOW, WATCH, OK }

    public record NotChecked(String part, String reason) {
    }

    public record Cause(
            Level level,
            String levelLabel,
            @Schema(example = "tags[1]") String field,
            @Schema(description = "The words as written, cut to 80 characters; empty for something missing.") String words,
            @JsonInclude(JsonInclude.Include.NON_NULL) String mark,
            @JsonInclude(JsonInclude.Include.NON_NULL) String owner,
            @JsonInclude(JsonInclude.Include.NON_NULL) String serialNumber,
            String why,
            String fix,
            @Schema(description = "What to send to POST /api/v1/feedback to report a false alarm about this cause.") FeedbackAddress feedback) {
    }

    public record FeedbackAddress(String pack, UUID checkId, int findingIndex) {
    }
}
