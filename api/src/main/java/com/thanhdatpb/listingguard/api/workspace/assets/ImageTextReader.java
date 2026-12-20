package com.thanhdatpb.listingguard.api.workspace.assets;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.ocr.OcrReading;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * Reads the text on stored pictures (ADR-104): the next unread one for the job, or one a person asks to have read again. One reading at a time in the
 * process. Nothing of a picture or of its text is logged.
 */
public class ImageTextReader {

    /** How often a ready sidecar may fail on one picture before the picture is called unreadable. */
    private static final int ATTEMPTS = 3;

    public enum Outcome {
        /** the text was read and kept */
        READ,
        /** the sidecar cannot do it now: what was kept before stays */
        NOT_READY,
        /** another picture is being read */
        BUSY,
        /** this person asked too often */
        LIMITED
    }

    /** {@code retryAfter} is in seconds, 0 where there is nothing to wait for. */
    public record Answer(Outcome outcome, long retryAfter) {
    }

    private final ListingAssets assets;
    private final OcrReader ocr;
    private final ImageTextProperties properties;
    private final Clock clock;
    private final Semaphore one = new Semaphore(1);
    private final Map<UUID, Deque<Long>> asked = new ConcurrentHashMap<>();
    /** The pictures a ready sidecar failed on, and how often; used only by the thread that holds {@link #one}. */
    private final Map<UUID, Integer> failures = new HashMap<>();

    ImageTextReader(ListingAssets assets, OcrReader ocr, ImageTextProperties properties, Clock clock) {
        this.assets = assets;
        this.ocr = ocr;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Reads one picture again for a person who may edit its listing.
     *
     * @throws ListingAssets.AssetException the listing is not seen, is not editable by the person, or has no such picture
     */
    public Answer readAgain(Actor actor, Listing listing, UUID assetId) {
        byte[] image = assets.toRead(actor, listing, assetId);
        long wait = take(actor.accountId());
        if (wait > 0) {
            return new Answer(Outcome.LIMITED, wait);
        }
        if (!one.tryAcquire()) {
            return new Answer(Outcome.BUSY, 5);
        }
        try {
            OcrReading reading = ocr.read(image);
            if (reading.status() == OcrReading.Status.NOT_READY || reading.status() == OcrReading.Status.NOT_ENABLED) {
                return new Answer(Outcome.NOT_READY, 0);
            }
            ImageText.Assembled read = ImageText.assemble(reading);
            assets.keepReading(actor, listing, assetId, read.status().name(), read.engine(), read.text());
            return new Answer(Outcome.READ, 0);
        } finally {
            one.release();
        }
    }

    /** Reads the oldest picture nobody has read; false when there is none, or nothing can be read now, so the job waits. */
    public boolean readNext() {
        if (!one.tryAcquire()) {
            return false;
        }
        try {
            Optional<ListingAssets.Unread> next = assets.nextUnread();
            if (next.isEmpty()) {
                return false;
            }
            ListingAssets.Unread unread = next.get();
            Optional<byte[]> image = assets.bytes(unread);
            if (image.isEmpty()) {
                // the object is gone: it can never be read, and it must not stand in front of the others
                assets.keepRead(unread, new ImageText.Assembled(ImageText.Status.FAILED, null, null));
                return true;
            }
            OcrReading reading = ocr.read(image.get());
            if (reading.status() == OcrReading.Status.NOT_ENABLED) {
                return false;
            }
            if (reading.status() == OcrReading.Status.NOT_READY
                    && (ocr.state() != SidecarState.READY || failures.merge(unread.assetId(), 1, Integer::sum) < ATTEMPTS)) {
                return false;
            }
            failures.remove(unread.assetId());
            assets.keepRead(unread, ImageText.assemble(reading));
            return true;
        } finally {
            one.release();
        }
    }

    /** Counts one reading of this person and returns 0, or the seconds until the next is allowed (counting nothing). */
    private long take(UUID accountId) {
        long now = clock.millis();
        Deque<Long> times = asked.computeIfAbsent(accountId, key -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() >= 60_000) {
                times.pollFirst();
            }
            if (times.size() >= properties.perMinute()) {
                return Math.max(1, (60_000 - (now - times.peekFirst()) + 999) / 1000);
            }
            times.addLast(now);
            return 0;
        }
    }
}
