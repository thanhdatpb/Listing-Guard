package com.thanhdatpb.listingguard.client.model;

import java.util.List;

/**
 * One row of a checked table, in the order it was sent.
 *
 * @param index    position of the row in the request, starting at 1
 * @param line     line of the row in the table, counting the header as line 1
 * @param sku      SKU of the row, when the table has one; null otherwise
 * @param level    how the row stands
 * @param summary  short Vietnamese sentence summarising the row
 * @param findings findings of the row, in the order the checks report them
 */
public record SheetCheckRow(
        int index,
        int line,
        String sku,
        SheetRowLevel level,
        String summary,
        List<SheetCheckFinding> findings) {

    public SheetCheckRow {
        findings = Copies.list(findings);
    }
}
