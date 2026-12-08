package com.thanhdatpb.listingguard.api.sheet;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * A table of listings to check, as the Google Sheets add-on sends it (ADR-089): the header names and the data rows,
 * not a file and not pasted text. The server guesses what each column is from its header, exactly as the bulk check
 * does; {@code mapping} corrects a guess by header name.
 */
@JsonPropertyOrder({"marketplace", "scope", "columns", "rows", "mapping", "product_type"})
public record SheetCheckRequest(
        @Schema(description = "Marketplace code, case-insensitive. Supported: ETSY, AMAZON.", example = "ETSY")
        @NotBlank String marketplace,
        @Schema(description = "How much of each listing to check. 'content' (the default) checks only the fields the table "
                + "has a column for, so a Sheet without a category, price or quantity column is not reported missing them; "
                + "'full' checks every required field, as POST /api/v1/checks does.",
                example = "content", allowableValues = {"content", "full"})
        String scope,
        @Schema(description = "Header names of the table, in column order.")
        @NotNull @Size(min = 1) List<String> columns,
        @Schema(description = "Data rows, one array of cell values per row, in the same order as 'columns'. A row may hold "
                + "fewer cells than there are columns; the missing cells count as empty. At most 200 rows: a larger table is "
                + "refused as a whole, never cut, so the answer never shifts against the Sheet.")
        @NotNull @Size(min = 1, max = 200) List<List<String>> rows,
        @Schema(description = "Optional correction of the guessed column mapping: a header name to a column target "
                + "('title', 'description', 'tags', 'brand', 'sku', 'price', 'quantity', ...). A header left out keeps its "
                + "guess; an unknown target is refused.", nullable = true)
        Map<String, String> mapping,
        @Schema(description = "Optional trademark product type, a key the active trademark ruleset declares.",
                example = "apparel", nullable = true)
        @JsonProperty("product_type") String productType) {
}
