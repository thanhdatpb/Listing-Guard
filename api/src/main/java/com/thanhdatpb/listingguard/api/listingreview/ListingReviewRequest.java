package com.thanhdatpb.listingguard.api.listingreview;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/** The body of {@code POST /api/v1/listing-reviews} (ADR-145): a listing as plain text. Only the marketplace and the title are needed. */
public record ListingReviewRequest(
        @Schema(description = "ETSY or AMAZON, case-insensitive.", example = "ETSY") @NotBlank @Size(max = 16) String marketplace,
        @NotBlank @Size(max = 1000) String title,
        @Schema(description = "Etsy tags: a list, or one text with commas or line breaks between the tags.")
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY) @Size(max = 100) List<@Size(max = 2000) String> tags,
        @Schema(description = "Amazon bullet points: a list, or one text with a line for each.")
        @JsonProperty("bullet_points") @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        @Size(max = 30) List<@Size(max = 5000) String> bulletPoints,
        @Size(max = 20000) String description,
        @JsonProperty("search_terms") @Size(max = 5000) String searchTerms,
        @Size(max = 500) String brand,
        @Schema(description = "What the product is, in plain words such as \"áo thun\" or \"mug\".", example = "áo thun")
        @Size(max = 100) String product,
        @Schema(description = "The words printed on the product.") @JsonProperty("printed_text") @Size(max = 5000) String printedText,
        @Schema(description = "Request advisory context for trademark findings when authorized.")
        @JsonProperty("explain_context") Boolean explainContext) {
}
