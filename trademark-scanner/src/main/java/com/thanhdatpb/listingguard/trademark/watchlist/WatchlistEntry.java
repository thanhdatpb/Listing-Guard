package com.thanhdatpb.listingguard.trademark.watchlist;

import java.util.List;
import java.util.Objects;

/**
 * One entry of a client's trademark watchlist (ADR-031): a mark the client wants reported wherever it appears, with the
 * variants it is also written as. Only enabled entries reach the scanner.
 *
 * @param id           the entry's stable id, as stored
 * @param mark         the mark as the client wrote it; shown in messages and evidence
 * @param aliases      other ways the mark is written (nicknames, abbreviations), as the client wrote them
 * @param niceClasses  the Nice classes the client noted, ascending; shown, not used to change a level
 * @param serialNumber a USPTO serial number (eight digits), or null
 * @param note         why the entry is listed (for example a claim the client received), or null
 * @param safeContexts phrases the entry does not apply inside (FP-1, ADR-088): a match that lies inside one is not reported
 * @param matchType    how a safe-context phrase matches: {@link MatchKind#WORD_BOUNDARY} (the default) or {@link MatchKind#SUBSTRING}
 */
public record WatchlistEntry(String id, String mark, List<String> aliases, List<Integer> niceClasses, String serialNumber,
                             String note, List<String> safeContexts, MatchKind matchType) {

    /** How a safe-context phrase matches (FP-1, ADR-088). */
    public enum MatchKind {
        /** The phrase matches as a run of whole words; a match is skipped when its words lie inside that run. */
        WORD_BOUNDARY,
        /** The phrase matches as a raw substring of the normalized field; a match is skipped when it lies inside that substring. */
        SUBSTRING;

        /** The kind the stored value names; null or blank is the default, an unknown value is refused. */
        public static MatchKind of(String value) {
            if (value == null || value.isBlank()) {
                return WORD_BOUNDARY;
            }
            try {
                return MatchKind.valueOf(value.strip().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                throw new IllegalArgumentException("Unknown watchlist match type: " + value);
            }
        }
    }

    /** An entry without safe contexts, as lists written before FP-1 (V85) read. */
    public WatchlistEntry(String id, String mark, List<String> aliases, List<Integer> niceClasses, String serialNumber,
                          String note) {
        this(id, mark, aliases, niceClasses, serialNumber, note, List.of(), MatchKind.WORD_BOUNDARY);
    }

    public WatchlistEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(mark, "mark");
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
        niceClasses = niceClasses == null ? List.of() : List.copyOf(niceClasses);
        safeContexts = safeContexts == null ? List.of() : List.copyOf(safeContexts);
        matchType = matchType == null ? MatchKind.WORD_BOUNDARY : matchType;
    }

    /** The source id a serial number stands for, so that the ruleset's source links apply; empty without one. */
    public List<String> sourceIds() {
        return serialNumber == null ? List.of() : List.of("uspto:" + serialNumber);
    }
}
