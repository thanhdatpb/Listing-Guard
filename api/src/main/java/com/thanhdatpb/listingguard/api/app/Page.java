package com.thanhdatpb.listingguard.api.app;

/** Where a page of a numbered list stands (ADR-080 §1.2.5): {@code number} starts at 1. A screen that lists by number puts one of these in its view model. */
public record Page(int number, int size, long totalItems, int totalPages) {

    public static Page of(int number, int size, long totalItems) {
        if (number < 1 || size < 1 || totalItems < 0) {
            throw new IllegalArgumentException("A page needs a number and a size of at least 1 and a total of at least 0.");
        }
        return new Page(number, size, totalItems, (int) Math.max(1, (totalItems + size - 1) / size));
    }
}
