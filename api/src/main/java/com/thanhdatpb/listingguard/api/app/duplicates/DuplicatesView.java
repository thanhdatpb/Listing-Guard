package com.thanhdatpb.listingguard.api.app.duplicates;

import java.util.List;
import java.util.UUID;

/**
 * The view of the tab "Trùng nội bộ" (ADR-082 §3.3), the one thing the HTML of the Workbench and {@code GET /app-api/listings/{id}/duplicates} share.
 * {@code state} is {@code NOT_ENABLED}, {@code INCOMPLETE}, {@code NO_TEXT} or {@code COMPARED}; a client must never read "no line" as "no duplicate" unless it is
 * {@code COMPARED}. {@code similarElsewhere} is the whole of what is said about listings the person may not see.
 *
 * @param indexed listings the person sees whose vector is made, of {@code total} that have text
 * @param threshold the cosine similarity from which a listing is shown
 */
public record DuplicatesView(UUID listingId, String state, long indexed, long total, double threshold, List<Line> matches, boolean similarElsewhere) {

    /** {@code basis}: {@code MEANING}, {@code TITLE} (a near copy of the title) or {@code BOTH}. A score is null when that comparison did not find the listing. */
    public record Line(UUID listingId, String sku, String title, UUID accountId, String accountName, UUID projectId, String basis, Double similarity,
                       Double titleSimilarity) {
    }

    public DuplicatesView {
        matches = List.copyOf(matches);
    }
}
