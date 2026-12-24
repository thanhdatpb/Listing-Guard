package com.thanhdatpb.listingguard.api.app.listings;

/**
 * What the request of the list names (ADR-085). Every filter may be missing: a missing one is what the person chose last time, or the default of their role.
 * {@code page} starts at 1.
 *
 * @param project {@code all} or a project id; missing is the project the person left last
 * @param tab     {@code ATTENTION}, {@code DRAFT}, {@code REVIEW}, {@code READY}, {@code LIVE} or {@code ALL}
 * @param owner   {@code me}, {@code all}, {@code none} or the id of a person
 * @param issue   {@code all} or a cause: {@code TRADEMARK}, {@code MISSING}, {@code FEEDBACK}, {@code BLOCKED}, {@code ERROR}, {@code WATCH}
 * @param brand   the name of a brand; missing or blank is every brand. Not kept from one visit to the next
 * @param store   the name of a store; missing or blank is every store. Not kept from one visit to the next
 * @param group   {@code account} or {@code brand} for the subtotals of each; missing is none
 * @param view    {@code cause} for a row for each cause instead of each listing (ADR-125); anything else is the list of listings. Not kept from one visit to the next
 */
public record ListingIndexQuery(String project, String tab, String q, String account, String owner, String issue, int page, int size, String brand, String store,
                                String group, String view) {

    public static final int DEFAULT_SIZE = 50;
    public static final int MAX_SIZE = 200;

    public ListingIndexQuery {
        page = Math.max(1, page);
        size = size < 1 ? DEFAULT_SIZE : Math.min(MAX_SIZE, size);
    }

    /** Whether the list is asked for by cause. */
    boolean byCause() {
        return ListingIndexCauses.VIEW.equals(view);
    }

    /** Whether the request named any of the three filters that a person keeps from one visit to the next. */
    boolean namesFilters() {
        return account != null || owner != null || issue != null;
    }
}
