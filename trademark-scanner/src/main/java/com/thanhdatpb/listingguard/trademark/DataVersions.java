package com.thanhdatpb.listingguard.trademark;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Active versions of the catalog, data bundle and risk scorer that produced a scored scan (ADR-092/093). */
public record DataVersions(
        @JsonInclude(JsonInclude.Include.NON_NULL) String catalog,
        @JsonInclude(JsonInclude.Include.NON_NULL) String bundle,
        @JsonInclude(JsonInclude.Include.NON_NULL) String scorer) {
}
