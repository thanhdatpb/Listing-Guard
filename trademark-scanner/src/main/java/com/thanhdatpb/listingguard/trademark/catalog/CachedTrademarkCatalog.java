package com.thanhdatpb.listingguard.trademark.catalog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * A catalog that remembers the closest mark of the forms it was asked for (ADR-131), so that an audit of a whole store does not ask for the same words again.
 * One catalog instance is one immutable version, so an answer stays true as long as the instance lives. It is bounded: the form asked for longest ago goes first.
 * The forms are held in memory only and never logged.
 */
public final class CachedTrademarkCatalog implements TrademarkCatalog {

    private record Question(String form, double candidateThreshold, double finalThreshold) {
    }

    private final TrademarkCatalog catalog;
    private final Map<Question, Optional<CatalogMark>> answers;

    public CachedTrademarkCatalog(TrademarkCatalog catalog, int maxForms) {
        this.catalog = catalog;
        this.answers = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Question, Optional<CatalogMark>> eldest) {
                return size() > maxForms;
            }
        };
    }

    @Override
    public String version() {
        return catalog.version();
    }

    @Override
    public boolean mayHaveDistinctiveness() {
        return catalog.mayHaveDistinctiveness();
    }

    @Override
    public Optional<Set<String>> commonMarkWords(int minMarks) {
        return catalog.commonMarkWords(minMarks);
    }

    @Override
    public Map<String, CatalogMark> findExact(Collection<String> normalizedForms) {
        return catalog.findExact(normalizedForms);
    }

    @Override
    public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> normalizedForms, double candidateThreshold) {
        return catalog.fuzzyCandidates(normalizedForms, candidateThreshold);
    }

    @Override
    public Map<String, List<CatalogMark>> fuzzyBatchCandidates(Collection<String> forms, double threshold, int candidateBudget) {
        return catalog.fuzzyBatchCandidates(forms, threshold, candidateBudget);
    }

    @Override
    public Map<String, CatalogMark> closest(Collection<String> normalizedForms, double candidateThreshold, double finalThreshold) {
        Map<String, CatalogMark> found = new TreeMap<>();
        List<String> unknown = new ArrayList<>();
        synchronized (answers) {
            for (String form : new LinkedHashSet<>(normalizedForms)) {
                Optional<CatalogMark> known = answers.get(new Question(form, candidateThreshold, finalThreshold));
                if (known == null) {
                    unknown.add(form);
                } else {
                    known.ifPresent(mark -> found.put(form, mark));
                }
            }
        }
        if (!unknown.isEmpty()) {
            Map<String, CatalogMark> asked = catalog.closest(unknown, candidateThreshold, finalThreshold);
            synchronized (answers) {
                unknown.forEach(form -> answers.put(new Question(form, candidateThreshold, finalThreshold), Optional.ofNullable(asked.get(form))));
            }
            found.putAll(asked);
        }
        return found;
    }
}
