package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The request of {@code POST /api/v1/sheet-checks}: a table of listings as the Google Sheets add-on sends it.
 *
 * @param marketplace {@code ETSY} or {@code AMAZON}
 * @param scope       {@code content} (the default when null: only the fields the table has a column for are checked
 *                    for presence) or {@code full} (every required field, as {@code POST /api/v1/checks} does)
 * @param columns     header names of the table, in column order
 * @param rows        data rows, one array of cell values per row, in the same order as {@code columns}; at most 200
 * @param mapping     optional correction of the guessed column mapping: a header name to a column target
 * @param productType optional: one of the product types the active trademark ruleset declares, written exactly as
 *                    declared; an undeclared one is refused with {@code 400 unknown-product-type}
 */
public record SheetCheckRequest(
        String marketplace,
        String scope,
        List<String> columns,
        List<List<String>> rows,
        Map<String, String> mapping,
        @JsonProperty("product_type") String productType) {

    public SheetCheckRequest {
        Objects.requireNonNull(marketplace, "marketplace");
        Objects.requireNonNull(columns, "columns");
        Objects.requireNonNull(rows, "rows");
        columns = Copies.list(columns);
        rows = Copies.list(rows);
        mapping = Copies.map(mapping);
    }

    /** A request in the default content scope, without a mapping correction or a product type. */
    public static SheetCheckRequest of(String marketplace, List<String> columns, List<List<String>> rows) {
        return new SheetCheckRequest(marketplace, "content", columns, rows, null, null);
    }

    /** Never shows the rows: they are client data. */
    @Override
    public String toString() {
        return "SheetCheckRequest[marketplace=" + marketplace + ", scope=" + scope + ", columns=" + columns.size()
                + ", rows=" + rows.size() + ", productType=" + productType + "]";
    }
}
