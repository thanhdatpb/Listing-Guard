package com.thanhdatpb.listingguard.client.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * The answer of {@code POST /api/v1/sheet-checks} (schema {@code SheetCheckResult}): one row per input row, in the
 * order sent, with the versions that produced it.
 *
 * @param marketplace             marketplace code, upper case
 * @param scope                   scope the rows were checked under: {@code content} or {@code full}
 * @param rulesetVersion          version of the listing-rules ruleset that produced the findings
 * @param trademarkRulesetVersion version of the trademark ruleset
 * @param catalogVersion          version of the trademark catalog that was served, or null when no catalog is served
 * @param trademarkCheckedAt      date of the trademark data the ruleset was checked against; null when none is served
 * @param disclaimer              disclaimer of the active trademark ruleset, to show with the result
 * @param checkedAt               when this check ran
 * @param rows                    one result per input row, in the order the rows were sent
 * @param skippedFields           required fields no row of a content-scope table could be checked for, in ruleset order
 * @param notes                   notes that hold for the whole run
 * @param mapping                 what every column was read as, in column order
 */
public record SheetCheckResult(
        String marketplace,
        String scope,
        String rulesetVersion,
        String trademarkRulesetVersion,
        String catalogVersion,
        LocalDate trademarkCheckedAt,
        String disclaimer,
        Instant checkedAt,
        List<SheetCheckRow> rows,
        List<String> skippedFields,
        List<String> notes,
        List<SheetCheckColumn> mapping) {

    public SheetCheckResult {
        rows = Copies.list(rows);
        skippedFields = Copies.list(skippedFields);
        notes = Copies.list(notes);
        mapping = Copies.list(mapping);
    }
}
