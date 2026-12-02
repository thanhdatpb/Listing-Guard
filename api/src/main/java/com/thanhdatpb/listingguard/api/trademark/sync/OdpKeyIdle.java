package com.thanhdatpb.listingguard.api.trademark.sync;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Warns the operator that the USPTO Open Data Portal key is not being used: an ODP key that stays unused for 90 days is
 * deleted (public ODP documentation, "Unused API Key and Deletion Policy"), and a new one needs the ID.me check again. The
 * warning is shown by {@code admin catalog list} and written to the log every few hours, and it starts at
 * {@code sync.download.key-idle-warning} (60 days), a month before the deletion. It reads only the state of the
 * {@code uspto-sync} runs; it calls nothing and never holds the key.
 */
@Component
public class OdpKeyIdle {

    private static final Logger log = LoggerFactory.getLogger(OdpKeyIdle.class);

    private final UsptoSyncProperties properties;
    private final UsptoSyncStore store;
    private final Clock clock;

    @Autowired
    public OdpKeyIdle(UsptoSyncProperties properties, UsptoSyncStore store) {
        this(properties, store, Clock.systemUTC());
    }

    OdpKeyIdle(UsptoSyncProperties properties, UsptoSyncStore store, Clock clock) {
        this.properties = properties;
        this.store = store;
        this.clock = clock;
    }

    /** The warning, or empty when no key is set, the download is off, or the last download run is recent. */
    public Optional<String> warning() {
        UsptoSyncProperties.Download download = properties.download();
        if (!download.enabled() || !download.hasKey()) {
            return Optional.empty();
        }
        Optional<Instant> last = store.lastDownloadRunEnd();
        if (last.isEmpty()) {
            return Optional.of("The ODP download is on and a key is set, but no uspto-sync download run has finished yet. A key "
                    + "that is not used for 90 days is deleted: run `uspto odp-check` and then uspto-sync.");
        }
        Duration idle = Duration.between(last.get(), clock.instant());
        if (idle.compareTo(download.keyIdleWarning()) < 0) {
            return Optional.empty();
        }
        long days = idle.toDays();
        return Optional.of("The ODP key was last used " + days + " days ago (the last download run ended " + last.get()
                + "). A key that is not used for 90 days is deleted, and a new one needs the ID.me check again"
                + " (khoá ODP không dùng " + days + " ngày: sau 90 ngày sẽ bị xoá). Run uspto-sync now.");
    }

    @Scheduled(initialDelayString = "PT10M", fixedDelayString = "PT6H")
    void log() {
        try {
            warning().ifPresent(text -> log.warn("{}", text));
        } catch (RuntimeException e) {
            log.debug("The ODP key idle check could not read the run state: {}", e.getClass().getSimpleName());
        }
    }
}
