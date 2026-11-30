package com.thanhdatpb.listingguard.api.workspace.queue;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The work queue and the bulk fixes (ADR-073). Off by default.
 *
 * @param enabled            whether the queue is on; needs the workspace, the console, the projects, the audit, the listing page, the families and their variations
 * @param previewMaxListings the most listings one preview, one bulk fix or one impact count reads; more is refused with a way to narrow it
 * @param previewWait        how long the request that starts a preview waits for it before it shows the progress instead
 * @param previewKeep        how long a finished preview is kept, in memory, for the person who made it
 * @param sampleRows         how many rows with their cells before and after an impact lists
 * @param undoWindow         how long after a bulk fix it can be undone as a whole
 * @param badgeTtl           how long the count of the menu is kept for a person before it is counted again
 * @param pageSize           how many groups of work, and how many sets of an open group, a page shows
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.queue")
public record QueueProperties(@DefaultValue("false") boolean enabled, @DefaultValue("2000") int previewMaxListings, @DefaultValue("1500ms") Duration previewWait,
                              @DefaultValue("30m") Duration previewKeep, @DefaultValue("20") int sampleRows, @DefaultValue("24h") Duration undoWindow,
                              @DefaultValue("60s") Duration badgeTtl, @DefaultValue("20") int pageSize) {

    public QueueProperties {
        if (previewMaxListings < 1 || previewMaxListings > 10_000) {
            throw new IllegalStateException("listing-guard.workspace.queue.preview-max-listings must be from 1 to 10000.");
        }
        if (sampleRows < 1 || pageSize < 1) {
            throw new IllegalStateException("listing-guard.workspace.queue: sample-rows and page-size must be at least 1.");
        }
        if (previewWait.isNegative() || previewKeep.isNegative() || previewKeep.isZero() || undoWindow.isNegative() || badgeTtl.isNegative()) {
            throw new IllegalStateException("listing-guard.workspace.queue: the durations must not be negative, and preview-keep must be more than zero.");
        }
    }
}
