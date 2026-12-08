package com.thanhdatpb.listingguard.api.sheet;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/** What one column of the table was read as: its header and the target the check used for it. */
@JsonPropertyOrder({"header", "target"})
public record SheetCheckColumn(
        @Schema(description = "Header name as sent in the request.", example = "Title")
        String header,
        @Schema(description = "Column target the check used ('title', 'description', 'tags', ...); null when the column "
                + "was skipped and its cells were not checked.", example = "title", nullable = true)
        String target) {
}
