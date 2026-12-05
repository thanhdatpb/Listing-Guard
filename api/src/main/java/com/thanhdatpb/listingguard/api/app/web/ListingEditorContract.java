package com.thanhdatpb.listingguard.api.app.web;

import java.util.List;

/** Reserved model for the listing editor. Preview roles and anchors confer no project grants. */
public final class ListingEditorContract {

    public enum Tab { CONTENT, IMAGES, HISTORY }

    public static final List<Tab> PILOT_TABS = List.of(Tab.CONTENT, Tab.IMAGES, Tab.HISTORY);

    public enum PreviewRole { PRODUCT_DESIGN, MARVEL }

    public enum Region { IMAGE, APLUS, VIDEO, TEXT }

    public record FeedbackAnchor(Region region, String targetId, String field) {
    }

    private ListingEditorContract() {
    }
}
