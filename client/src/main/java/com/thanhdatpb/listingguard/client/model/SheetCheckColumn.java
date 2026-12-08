package com.thanhdatpb.listingguard.client.model;

/**
 * What one column of the table was read as.
 *
 * @param header the header name as sent in the request
 * @param target the column target the check used ({@code title}, {@code description}, {@code tags}, ...); null when
 *               the column was skipped and its cells were not checked
 */
public record SheetCheckColumn(
        String header,
        String target) {
}
