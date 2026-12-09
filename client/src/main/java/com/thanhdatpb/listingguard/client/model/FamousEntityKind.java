package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** The kind of a famous entity matched by a mark look-up (schema {@code MarkFamousEntity}). */
public enum FamousEntityKind {
    /** A brand. */
    BRAND,
    /** A fictional character. */
    CHARACTER,
    /** A franchise. */
    FRANCHISE,
    /** A sports team. */
    SPORTS_TEAM,
    /** A celebrity. */
    CELEBRITY,
    /** A value this version of the SDK does not know (a newer server). Never treat it as a clean result. */
    @JsonEnumDefaultValue
    UNRECOGNIZED
}
