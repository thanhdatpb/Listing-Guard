package com.thanhdatpb.listingguard.api.sheet;

import io.swagger.v3.oas.annotations.media.Schema;

/** How a row of a sheet check stands: the same words the bulk check shows (ADR-029, ADR-052). */
@Schema(description = "How a row stands: OK (clean), OK_CONTENT (clean for the columns the table has), WARNING, ERROR, "
        + "UNREADABLE (the row could not be read), NOT_CHECKED (no check ran for it) or EMPTY (a blank row).")
public enum SheetRowLevel {
    OK,
    OK_CONTENT,
    WARNING,
    ERROR,
    UNREADABLE,
    NOT_CHECKED,
    EMPTY
}
