package com.thanhdatpb.listingguard.trademark.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Read-only extension point for a song title/lyric reference source.
 *
 * <p>No real catalog is shipped yet: there is no lyric database in this repository. Production
 * callers may plug one in later behind this port; until then {@link #EMPTY} keeps the quote_lyric
 * rule silent.</p>
 */
public interface SongLyricLookup {

    SongLyricLookup EMPTY = forms -> Map.of();

    /** Returns matching song references keyed by normalized query form (title or lyric line). */
    Map<String, List<SongLyricEntry>> findByNormalizedForms(Collection<String> normalizedForms);
}
