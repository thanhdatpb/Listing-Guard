package com.thanhdatpb.listingguard.api.trademark.watchlist;

import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistStore.Header;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistStore.StoredEntry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Where one watchlist lives (ADR-031, ADR-066): the client's own list or the list of one project. {@link WatchlistService} reads and replaces a
 * list only through this, so both lists have the same validation, the same revision guard and the same whole-list replacement.
 */
public interface WatchlistBacking {

    Optional<Header> header();

    List<StoredEntry> entries();

    List<StoredEntry> enabledEntries();

    /** Holds the row lock of the list's owner until the transaction ends; returns the current revision, 0 when it never had a list. */
    long lock();

    void replace(long revision, String actor, Instant now, List<StoredEntry> entries);

    /**
     * Records a safe-context change of one entry (FP-1, V85): who changed it, when, and the required reason. The caller
     * runs it in the transaction of the replacement, after {@link #replace}.
     */
    void recordSafeContextHistory(UUID entryId, String actor, Instant now, String reason, List<String> safeContexts,
                                  String matchType);

    /** The lists of the projects of a client (ADR-066), implemented by the projects' own store; absent while the projects are off. */
    interface Projects {

        WatchlistBacking of(UUID clientId, UUID projectId);
    }
}
