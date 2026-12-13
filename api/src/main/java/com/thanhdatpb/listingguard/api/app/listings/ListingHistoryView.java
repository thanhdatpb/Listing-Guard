package com.thanhdatpb.listingguard.api.app.listings;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The view model of the history of a listing or of a set (ADR-094, step 7e). A listing that stands alone keeps its versions: the person compares two of them
 * column by column and puts one back as a new version. A set keeps its saves: the person opens one and reads what it did to each child. The words (the kind of
 * a change, the status, who, when) are decided on the server; the screen only draws them. Every cell text in it is the person's own.
 */
public final class ListingHistoryView {

    private ListingHistoryView() {
    }

    /**
     * The history of {@code sku}. {@code kind} is {@code SINGLE} (then {@code versions}, and with {@code compare} the {@code changes} from version {@code from} to
     * version {@code to}) or {@code SET} (then {@code saves}, and with {@code open} the {@code children} that save wrote). {@code keep} is how many versions of a
     * listing, or saves of a set, are kept. {@code unknown} says one of the versions asked for is no longer kept.
     */
    @Schema(name = "ListingHistory")
    public record History(String id, String kind, String sku, int keep, long current, boolean canRestore, List<Version> versions, long from, long to,
                          boolean compare, boolean unknown, List<Change> changes, List<Save> saves, String open, List<ChildChange> children) {
    }

    /**
     * A version of a listing; {@code restorable} is false for the current one and for a person who may not edit the listing. {@code run} is the bulk fix that wrote
     * it, when one did (the page of the run is {@code /app/listings/bulk-fix/runs/{run}}).
     */
    @Schema(name = "ListingHistoryVersion")
    public record Version(long version, String kind, String status, String by, String when, boolean current, boolean restorable, String run) {
    }

    /** A column that differs: its header, the field of the product it is (empty when it has none), what it said and what it says. */
    @Schema(name = "ListingHistoryChange")
    public record Change(String header, String target, String before, String after) {
    }

    /** A save of a set: what kind, the status it moved to when it is a change of status, who, when, and how many listings it wrote and left alone. */
    @Schema(name = "ListingHistorySave")
    public record Save(String id, String kind, String detail, String by, String when, int changed, int unchanged) {
    }

    /** What one save did to one child: the columns that changed. {@code gone} says the history of the child no longer holds this version. */
    @Schema(name = "ListingHistoryChild")
    public record ChildChange(String id, String sku, String kind, String status, boolean gone, List<Change> changes) {
    }

    /** Put {@code version} back as a new version of the listing, which the person saw at {@code expected}. */
    @Schema(name = "ListingRestore")
    public record Restore(long version, long expected) {
    }
}
