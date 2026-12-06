package com.thanhdatpb.listingguard.api.app.listings;

import java.util.List;

/**
 * What a bulk action of the list did, set by set (ADR-085): how many sets were done, and for each set that was not, why in the words of the reader. The screen
 * shows the lines and takes back its optimistic change for the sets that were not done.
 *
 * @param done  how many sets were sent or given
 * @param rows  how many listings that moved
 * @param lines one line for each set that was not done
 */
public record ListingActionResult(int done, int rows, List<Line> lines) {

    /** {@code id} is that of the set; {@code text} says why it was not done. */
    public record Line(String id, String sku, String text) {
    }
}
