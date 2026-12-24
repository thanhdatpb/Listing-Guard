package com.thanhdatpb.listingguard.trademark.catalog;

import com.thanhdatpb.listingguard.trademark.match.Similarity;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The versioned mark catalog the scanner reads (ADR-009). A catalog instance is one immutable version: it makes no
 * network call during a check, and everything it is asked is in normalized form (see {@code TextNormalizer}).
 * The PostgreSQL adapter (a later PR) answers {@link #fuzzyCandidates} with {@code pg_trgm} under a
 * transaction-local threshold; {@link InMemoryTrademarkCatalog} does the same in memory for tests.
 */
public interface TrademarkCatalog {

    /** Identifies this catalog version; recorded in evidence and in the analysis fingerprint by the caller. */
    String version();

    /** False for a catalog version known to predate distinctiveness metadata. */
    default boolean mayHaveDistinctiveness() {
        return true;
    }

    /**
     * The marks whose normalized form equals one of {@code normalizedForms} (a token or n-gram of tokens joined by
     * one space). The result is keyed by the form that matched, in binary order of the form; forms without a mark
     * are absent.
     */
    Map<String, CatalogMark> findExact(Collection<String> normalizedForms);

    /**
     * Candidate marks for each bounded token or n-gram: marks whose trigram similarity to it is at least
     * {@code candidateThreshold}. This only narrows the search; the scanner scores the candidates and applies the
     * final threshold itself. Forms without candidates are absent. Forms are in binary order and the candidates of a form in binary order
     * of the normalized mark.
     */
    Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> normalizedForms, double candidateThreshold);

    /**
     * The closest mark of each form that reaches {@code finalThreshold} by {@link Similarity}: the highest score, then the first in binary order. That is all a
     * fuzzy finding comes from, so an adapter may remember it ({@link CachedTrademarkCatalog}, ADR-131). Forms without one are absent.
     */
    default Map<String, CatalogMark> closest(Collection<String> forms, double candidateThreshold, double finalThreshold) {
        Map<String, CatalogMark> closest = new LinkedHashMap<>();
        fuzzyCandidates(forms, candidateThreshold).forEach((form, marks) -> {
            CatalogMark best = null;
            double bestScore = 0;
            for (CatalogMark mark : marks) {
                double score = Similarity.score(form, mark.normalized());
                if (score >= finalThreshold && (best == null || score > bestScore || score == bestScore && mark.normalized().compareTo(best.normalized()) < 0)) {
                    best = mark;
                    bestScore = score;
                }
            }
            if (best != null) {
                closest.put(form, best);
            }
        });
        return closest;
    }

    /** Bounded batch lookup; implementations may enforce the candidate budget while reading results. */
    default Map<String, List<CatalogMark>> fuzzyBatchCandidates(Collection<String> forms, double threshold,
                                                                 int candidateBudget) {
        var candidates = fuzzyCandidates(forms, threshold);
        if (candidates.values().stream().mapToLong(List::size).sum() > candidateBudget) {
            throw new CatalogLookupLimitException();
        }
        return candidates;
    }
}
