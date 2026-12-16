package com.thanhdatpb.listingguard.trademark.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Read-only extension point for a song title/lyric reference source.
 *
 * <p>No lawful bulk source for lyric lines is available, and no song catalog ships in this
 * repository. Production therefore uses {@link #EMPTY}; only a title list may be loaded, and a
 * title match is a review signal rather than a copyright finding.</p>
 */
public interface SongLyricLookup {

    SongLyricLookup EMPTY = forms -> Map.of();

    /** Returns matching song references keyed by normalized query form (title or lyric line). */
    Map<String, List<SongLyricEntry>> findByNormalizedForms(Collection<String> normalizedForms);
}
