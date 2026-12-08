package com.thanhdatpb.listingguard.trademark.catalog;

/**
 * The per-mark signals of the step-3 data bundle (ADR-092 §6), as the risk scorer reads them.
 *
 * <p>TODO (PHASE-1 step 3): none of these tables exists on {@code main} yet — the step-3 branch
 * {@code feature/catalog-enrichment} builds them ({@code tm_text_stats}, {@code tm_disclaimer},
 * {@code tm_owner}, {@code tm_goods}, {@code tm_mark} extra columns) from the Hugging Face USPTO Parquet
 * dataset, but its PR is not open. Until that merge, the scorer runs with a null lookup and these signals are
 * absent: every feature that only the bundle can answer is neutral (0 points) and recorded as missing in
 * evidence, never faked.
 *
 * <p>When the bundle lands, its loader implements {@link EnrichedSignalsLookup} (one lookup per matched mark,
 * null-safe: a mark the bundle does not know returns null or a record of nulls) and the API passes it to the
 * scorer. No scorer code changes: a non-null signal overrides the matching
 * {@link DistinctivenessSignals} value for that feature (the bundle is the newer, whole-catalog count), and a
 * null field in the record falls back to the distinctiveness signal. The three signals only the bundle can
 * answer — word frequency rank, disclaimed word, Supplemental Register — are carried here so the plug-in point
 * is visible, but v0 does not score them: they stay neutral until steps 4–5 calibrate weights for them (see
 * {@link com.thanhdatpb.listingguard.trademark.RiskScorer}).
 *
 * <p>All fields are nullable: null means the bundle does not know, and the scorer treats it as missing.
 *
 * @param sameMarkCount      live serials of the normalized text ({@code tm_text_stats}); overrides
 *                           {@code DistinctivenessSignals.sameMarkCount} when non-null
 * @param ownerCountSameMark distinct owners of the normalized text ({@code tm_owner} /
 *                           {@code tm_text_stats}); overrides {@code DistinctivenessSignals.ownerCountSameMark}
 *                           when non-null
 * @param dictionaryWord     the text is a dictionary word ({@code tm_text_stats}); overrides
 *                           {@code DistinctivenessSignals.dictionaryWord} when non-null
 * @param wordFrequencyRank  rank of the word in the frequency wordlist ({@code tm_text_stats}), 1 is the most
 *                           frequent; carried for a later scorer version, not scored in v0
 * @param disclaimedWord     the mark disclaims this word ({@code tm_disclaimer}); carried for a later scorer
 *                           version, not scored in v0
 * @param supplementalRegister the mark is on the Supplemental Register rather than the Principal Register
 *                           ({@code tm_mark}); carried for a later scorer version, not scored in v0
 */
public record EnrichedMarkSignals(Long sameMarkCount, Long ownerCountSameMark, Boolean dictionaryWord,
                                  Integer wordFrequencyRank, Boolean disclaimedWord, Boolean supplementalRegister) {

    /** A lookup of the bundle's signals for one matched mark; null-safe, see the record's documentation. */
    @FunctionalInterface
    public interface EnrichedSignalsLookup {
        EnrichedMarkSignals lookup(CatalogMark mark);
    }
}
