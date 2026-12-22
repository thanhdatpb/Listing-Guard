package com.thanhdatpb.listingguard.api.workspace.assets;

import com.thanhdatpb.listingguard.image.ocr.ImageText;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Pictures kept apart from the listings whose text the reading job of ADR-104 reads too (ADR-111: the designs checked before a listing exists). The job takes
 * the oldest unread picture of the listings and of every queue, one at a time in the process, and asks the sidecar exactly as it does for a listing's
 * picture. Nothing of a picture or of its text is logged.
 */
public interface ReadingQueue {

    /** A picture nobody has read, and when it was kept: the job reads the oldest first. */
    record Waiting(UUID id, Instant createdAt) {
    }

    /** The oldest picture of this queue, of any client, that was never read. */
    Optional<Waiting> nextUnread();

    /** The bytes of a picture of this queue; empty when its object is gone, and the job then keeps it as unreadable. */
    Optional<byte[]> bytes(UUID id);

    /** Keeps what was read on a picture, unless it was read or removed meanwhile. */
    void keepRead(UUID id, ImageText.Assembled read);
}
