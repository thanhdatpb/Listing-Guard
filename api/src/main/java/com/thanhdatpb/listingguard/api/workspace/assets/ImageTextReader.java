package com.thanhdatpb.listingguard.api.workspace.assets;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.ocr.OcrReading;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;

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
    /** The pictures kept apart from the listings that are read too (ADR-111); asked at each reading, so a queue made after this reader is found. */
    private final ObjectProvider<ReadingQueue> queues;
    private final Semaphore one = new Semaphore(1);
    private final Map<UUID, Deque<Long>> asked = new ConcurrentHashMap<>();
    /** The pictures a ready sidecar failed on, and how often; used only by the thread that holds {@link #one}. */
    private final Map<UUID, Integer> failures = new HashMap<>();

    ImageTextReader(ListingAssets assets, OcrReader ocr, ImageTextProperties properties, Clock clock, ObjectProvider<ReadingQueue> queues) {
        this.assets = assets;
        this.ocr = ocr;
        this.properties = properties;
        this.clock = clock;
        this.queues = queues;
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
            ImageText.Assembled read = ImageText.assemble(reading, properties.columns());
            assets.keepReading(actor, listing, assetId, read.status().name(), read.engine(), read.text());
            return new Answer(Outcome.READ, 0);
        } finally {
            one.release();
        }
    }

    /**
     * Reads the oldest picture nobody has read, of the listings or of a {@link ReadingQueue} (ADR-111); false when there is none, or nothing can be read now, so
     * the job waits.
     */
    public boolean readNext() {
        if (!one.tryAcquire()) {
            return false;
        }
        try {
            Next next = next();
            if (next == null) {
                return false;
            }
            Optional<byte[]> image = next.bytes().get();
            if (image.isEmpty()) {
                // the object is gone: it can never be read, and it must not stand in front of the others
                next.keep().accept(new ImageText.Assembled(ImageText.Status.FAILED, null, null));
                return true;
            }
            OcrReading reading = ocr.read(image.get());
            if (reading.status() == OcrReading.Status.NOT_ENABLED) {
                return false;
            }
            if (reading.status() == OcrReading.Status.NOT_READY
                    && (ocr.state() != SidecarState.READY || failures.merge(next.id(), 1, Integer::sum) < ATTEMPTS)) {
                return false;
            }
            failures.remove(next.id());
            next.keep().accept(ImageText.assemble(reading, properties.columns()));
            return true;
        } finally {
            one.release();
        }
    }

    /** The picture the job reads next: where its bytes are and where what was read goes. */
    private record Next(UUID id, Instant createdAt, Supplier<Optional<byte[]>> bytes, Consumer<ImageText.Assembled> keep) {
    }

    /** The oldest unread picture of the listings and of every queue; null when there is none. */
    private Next next() {
        List<Next> waiting = new ArrayList<>();
        assets.nextUnread().ifPresent(unread -> waiting.add(new Next(unread.assetId(), unread.createdAt(), () -> assets.bytes(unread),
                read -> assets.keepRead(unread, read))));
        queues.orderedStream().forEach(queue -> queue.nextUnread().ifPresent(found -> waiting.add(new Next(found.id(), found.createdAt(),
                () -> queue.bytes(found.id()), read -> queue.keepRead(found.id(), read)))));
        return waiting.stream().min(Comparator.comparing(Next::createdAt).thenComparing(Next::id)).orElse(null);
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
