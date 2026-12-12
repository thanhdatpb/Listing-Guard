package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;

/** The words the screens of the listings share for a status: the list and the page of one listing say it the same way. */
final class ListingLabels {

    private ListingLabels() {
    }

    /** The status as the screens group it: ready to export and approved are one word. */
    static Coded status(ConsoleMessages messages, ListingStatus status) {
        return switch (status) {
            case DRAFT -> new Coded("DRAFT", messages.get("app.ui.draft"));
            case IN_REVIEW -> new Coded("IN_REVIEW", messages.get("app.ui.inreview"));
            case CHANGES_REQUESTED -> new Coded("CHANGES_REQUESTED", messages.get("app.ui.changesrequested"));
            case READY_TO_EXPORT, APPROVED -> new Coded("READY", messages.get("app.ui.ready"));
            case EXPORTED -> new Coded("EXPORTED", messages.get("app.ui.exported"));
            case LIVE -> new Coded("LIVE", messages.get("app.ui.live"));
        };
    }
}
