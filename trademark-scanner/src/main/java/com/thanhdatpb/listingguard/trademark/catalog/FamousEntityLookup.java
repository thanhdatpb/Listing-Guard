package com.thanhdatpb.listingguard.trademark.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Read-only lookup for famous entities in a packaged snapshot or active data bundle (ADR-093 section 3). */
public interface FamousEntityLookup {

    FamousEntityLookup EMPTY = forms -> Map.of();

    /** Returns matching famous entities keyed by normalized query form (label or alias match). */
    Map<String, List<FamousEntity>> findByNormalizedForms(Collection<String> normalizedForms);
}
