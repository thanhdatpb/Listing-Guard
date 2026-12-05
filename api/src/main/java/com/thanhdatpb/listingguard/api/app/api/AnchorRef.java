package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Comment;
import java.util.UUID;

public record AnchorRef(Kind kind, UUID targetId, String field, PreviewZone zone) {
    public enum Kind {
        CELL, ASSET, PREVIEW_ZONE
    }

    public static AnchorRef fromComment(Comment comment) {
        UUID row = comment.listingId() == null ? comment.rootListingId() : comment.listingId();
        return new AnchorRef(Kind.CELL, row, comment.columnKey(), null);
    }
}
