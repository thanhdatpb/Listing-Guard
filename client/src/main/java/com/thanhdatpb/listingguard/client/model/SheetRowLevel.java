package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** How a row of a sheet check stands. */
public enum SheetRowLevel {
    OK,
    OK_CONTENT,
    WARNING,
    ERROR,
    UNREADABLE,
    NOT_CHECKED,
    EMPTY,
    /** A value this version of the SDK does not know (a newer server). */
    @JsonEnumDefaultValue
    UNRECOGNIZED
}
