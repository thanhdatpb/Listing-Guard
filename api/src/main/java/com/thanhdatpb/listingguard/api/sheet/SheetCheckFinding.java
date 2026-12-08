package com.thanhdatpb.listingguard.api.sheet;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One finding of a checked row, with the cell it points at: the column header and the passage (the value the rule is
 * about, or the flagged span of the cell). The add-on writes the column and passage into the Sheet as a note.
 */
@JsonPropertyOrder({"ruleId", "level", "field", "column", "text", "message", "suggestion"})
public record SheetCheckFinding(
        @Schema(description = "Rule id, such as 'title_length' or a trademark rule id.", example = "title_length")
        String ruleId,
        @Schema(description = "Level of the finding: 'error', 'warning' or 'info' for a listing rule, 'high', 'medium' or "
                + "'low' for a trademark risk.", example = "error")
        String level,
        @Schema(description = "Listing field the finding is about, such as 'title' or 'tags'.", example = "title",
                nullable = true)
        String field,
        @Schema(description = "Header of the column the finding points at, as sent in the request; null when the finding "
                + "names no column.", example = "Title", nullable = true)
        String column,
        @Schema(description = "The flagged passage: the value the rule is about, or the flagged span of the cell. Null when "
                + "there is no passage to show; the add-on then shows the cell itself.", nullable = true)
        String text,
        @Schema(description = "Short Vietnamese sentence saying what is wrong.", example = "Tiêu đề dài 159 ký tự, tối đa 140.")
        String message,
        @Schema(description = "Suggestion of the rule, when it has one.", nullable = true)
        String suggestion) {
}
