package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** The verdict of one screened phrase (schema {@code MarkScreenPhrase}); {@code CLEAR} is never a legal clearance. */
public enum MarkVerdict {
    /** A high-risk candidate was found. */
    BLOCK,
    /** A candidate needs a reviewer. */
    REVIEW,
    /** No candidate was found in the active catalog. */
    CLEAR,
    /** A value this version of the SDK does not know (a newer server). Never treat it as a clean result. */
    @JsonEnumDefaultValue
    UNRECOGNIZED
}
