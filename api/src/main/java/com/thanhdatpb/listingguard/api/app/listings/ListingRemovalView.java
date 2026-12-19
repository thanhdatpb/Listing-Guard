package com.thanhdatpb.listingguard.api.app.listings;

/**
 * The question asked before a file that takes listings off Amazon is made (ADR-099).
 *
 * @param title  how many SKUs of which account
 * @param detail what the file asks and what stays as it is
 * @param skus   the number to send back when the person confirms
 */
public record ListingRemovalView(String title, String detail, int skus) {
}
