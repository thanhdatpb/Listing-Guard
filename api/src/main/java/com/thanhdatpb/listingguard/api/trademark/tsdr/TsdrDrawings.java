package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.trademark.UsptoConvertProperties;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

/**
 * Asks the USPTO TSDR for the drawings of marks (ADR-118), one after another, under everything the status job keeps to (ADR-009, ADR-113): its settings and
 * key, its lock, its pace, its tries, and its proof before a {@code 404} is believed. Nothing is stored here, neither a drawing nor an answer.
 */
@Component
public class TsdrDrawings {

    /**
     * How a run ended.
     *
     * @param received the drawings handed on
     * @param missing  the serial numbers the TSDR has no drawing of
     * @param failed   those it gave no answer for; a later run may ask again
     * @param stopped  why nothing more was asked, or null when every one was asked
     */
    public record Outcome(int received, List<String> missing, List<String> failed, String stopped) {
    }

    private final TsdrProperties properties;
    private final TsdrStatusStore store;
    private final TsdrStatusLock lock;
    private final UsptoConvertProperties convert;
    private final ResourceLoader resources;
    private final Clock clock;

    public TsdrDrawings(TsdrProperties properties, TsdrStatusStore store, TsdrStatusLock lock, UsptoConvertProperties convert, ResourceLoader resources, Clock clock) {
        this.properties = properties;
        this.store = store;
        this.lock = lock;
        this.convert = convert;
        this.resources = resources;
        this.clock = clock;
    }

    /** Refuses a run that could ask nothing: the calls are off, or there is no key. */
    public void requireReady() {
        if (!properties.download().enabled() || !properties.download().hasKey()) {
            throw new IllegalArgumentException("Asking the USPTO for drawings needs listing-guard.trademark.tsdr.download.enabled=true and LISTING_GUARD_TSDR_API_KEY.");
        }
    }

    /** Asks for the drawing of each serial number and hands it on as the TSDR sent it; the caller checks what it is. */
    public Outcome fetch(List<String> serials, BiConsumer<String, byte[]> use) throws IOException {
        requireReady();
        UsptoStatusMap statusMap = UsptoStatusMap.parse(resources.getResource(convert.statusMap()).getContentAsString(StandardCharsets.UTF_8));
        TsdrClient client = new TsdrClient(properties.download(), clock, duration -> Thread.sleep(duration.toMillis()));
        Optional<TsdrStatusLock.Held> held = lock.acquire(properties.lockWait());
        if (held.isEmpty()) {
            return new Outcome(0, List.of(), List.of(), "Another run that asks the TSDR holds the lock; nothing was asked.");
        }
        int received = 0;
        int consecutive = 0;
        String stopped = null;
        List<String> missing = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        try (var ignored = held.get()) {
            store.lastCallAt().ifPresent(client::lastCalledAt);
            TsdrCalls calls = new TsdrCalls(client, new TsdrAnswers(properties.fields(), statusMap, clock));
            for (String serial : serials) {
                TsdrCalls.Drawing drawing = calls.drawing(serial);
                if (drawing.bytes() != null) {
                    received++;
                    consecutive = 0;
                    use.accept(serial, drawing.bytes());
                    continue;
                }
                if (drawing.endsRun()) {
                    stopped = drawing.message();
                    break;
                }
                if (drawing.result() == TsdrStatusStore.CallResult.NOT_FOUND) {
                    missing.add(serial);
                    consecutive = 0;
                    continue;
                }
                failed.add(serial);
                if (++consecutive >= properties.maxConsecutiveFailures()) {
                    stopped = consecutive + " calls in a row failed; the last: " + drawing.message();
                    break;
                }
            }
            // no row says when this run asked last, so the lock is kept until the next holder may ask
            Thread.sleep(properties.download().minInterval().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stopped = "Interrupted.";
        }
        return new Outcome(received, missing, failed, stopped);
    }
}
