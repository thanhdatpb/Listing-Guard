package com.thanhdatpb.listingguard.trademark.catalog;

import java.util.Set;

/**
 * Enriched per-mark and per-serial bundle signals joined at scan time when scoring is enabled (ADR-092/093).
 * Any null field means data is unavailable in the bundle; missing data contributes 0 and never raises risk.
 */
public record MarkBundleSignals(
        Integer liveSerialCount,
        Integer distinctOwnerCount,
        Boolean dictionaryWord,
        Double wordZipf,
        Set<String> disclaimedTokens,
        Integer maxOwnerPortfolioSize,
        Integer drawingCode,
        MarkRegister register,
        FamousEntity famousEntity) {

    public MarkBundleSignals {
        disclaimedTokens = disclaimedTokens == null ? Set.of() : Set.copyOf(disclaimedTokens);
    }
}
