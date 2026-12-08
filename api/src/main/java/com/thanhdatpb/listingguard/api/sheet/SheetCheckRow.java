package com.thanhdatpb.listingguard.api.sheet;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** One row of the checked table, in the order it was sent. */
@JsonPropertyOrder({"index", "line", "sku", "level", "summary", "findings"})
public record SheetCheckRow(
        @Schema(description = "Position of the row in the request, starting at 1.")
        int index,
        @Schema(description = "Line of the row in the table, counting the header as line 1.")
        int line,
        @Schema(description = "SKU of the row, when the table has one.", nullable = true)
        String sku,
        @Schema(description = "How the row stands.")
        SheetRowLevel level,
        @Schema(description = "Short Vietnamese sentence summarising the row: its main finding, or that it is clean.")
        String summary,
        @Schema(description = "Findings of the row, in the order the checks report them.")
        List<SheetCheckFinding> findings) {
}
