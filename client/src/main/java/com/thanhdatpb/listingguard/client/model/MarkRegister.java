package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** The USPTO register of a serial record (schema {@code MarkLookupSerial}). */
public enum MarkRegister {
    /** The Principal Register. */
    PRINCIPAL,
    /** The Supplemental Register. */
    SUPPLEMENTAL,
    /** The register is not recorded. */
    UNKNOWN,
    /** A value this version of the SDK does not know (a newer server). Never treat it as a clean result. */
    @JsonEnumDefaultValue
    UNRECOGNIZED
}
