package com.thanhdatpb.listingguard.api.sheet;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Result of checking a table of listings: one row per input row, in the input's order, with the versions that produced
 * it. The versions are the same for every row of the run, so they sit on the result rather than on each row.
 */
@JsonPropertyOrder({"marketplace", "scope", "rulesetVersion", "trademarkRulesetVersion", "catalogVersion",
        "trademarkCheckedAt", "disclaimer", "checkedAt", "rows", "skippedFields", "notes", "mapping"})
public record SheetCheckResult(
        @Schema(description = "Marketplace code, upper case.", example = "ETSY")
        String marketplace,
        @Schema(description = "Scope the rows were checked under: 'content' or 'full'.", example = "content")
        String scope,
        @Schema(description = "Version of the listing-rules ruleset that produced the findings.", example = "etsy-2026-12")
        String rulesetVersion,
        @Schema(description = "Version of the trademark ruleset.", example = "trademark-2026-12")
        String trademarkRulesetVersion,
        @Schema(description = "Version of the trademark catalog that was served, or null when no catalog is served (a "
                + "watchlist-only check).", nullable = true)
        String catalogVersion,
        @Schema(description = "Date of the trademark data the ruleset was checked against.", nullable = true)
        LocalDate trademarkCheckedAt,
        @Schema(description = "Disclaimer of the active trademark ruleset, printed unchanged next to the table.")
        String disclaimer,
        @Schema(description = "When this check ran.")
        Instant checkedAt,
        @Schema(description = "One result per input row, in the order the rows were sent.")
        List<SheetCheckRow> rows,
        @Schema(description = "Required fields no row of a content-scope table could be checked for, because the table has "
                + "no column for them, in ruleset order; empty for a full check.")
        List<String> skippedFields,
        @Schema(description = "Notes that hold for the whole run: what a content check left out, a check that did not run, "
                + "a quota that ran out.")
        List<String> notes,
        @Schema(description = "What every column was read as, in column order, so the caller can show the guessed mapping "
                + "and remember a correction by header name.")
        List<SheetCheckColumn> mapping) {
}
