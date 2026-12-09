package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.List;

/** Client-side request DTO for {@code POST /api/v1/marks/screen}. */
@JsonPropertyOrder({"phrases", "marketplace", "product_type"})
public record MarkScreenRequest(
        List<String> phrases,
        @JsonInclude(JsonInclude.Include.NON_NULL) String marketplace,
        @JsonProperty("product_type") @JsonInclude(JsonInclude.Include.NON_NULL) String productType) {
}
