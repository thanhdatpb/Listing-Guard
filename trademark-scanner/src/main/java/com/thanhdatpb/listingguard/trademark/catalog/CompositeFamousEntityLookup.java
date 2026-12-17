package com.thanhdatpb.listingguard.trademark.catalog;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Combines ordered famous-entity sources while returning each Wikidata QID only once per form. */
public final class CompositeFamousEntityLookup implements FamousEntityLookup {

    private final List<FamousEntityLookup> lookups;

    public CompositeFamousEntityLookup(List<FamousEntityLookup> lookups) {
        this.lookups = List.copyOf(lookups);
    }

    @Override
    public Map<String, List<FamousEntity>> findByNormalizedForms(Collection<String> normalizedForms) {
        if (normalizedForms == null || normalizedForms.isEmpty()) {
            return Map.of();
        }
        Map<String, LinkedHashMap<String, FamousEntity>> merged = new LinkedHashMap<>();
        for (FamousEntityLookup lookup : lookups) {
            Map<String, List<FamousEntity>> matches = Objects.requireNonNull(
                    lookup.findByNormalizedForms(normalizedForms), "famous entity lookup result");
            matches.forEach((form, entities) -> {
                LinkedHashMap<String, FamousEntity> byId = merged.computeIfAbsent(form, ignored -> new LinkedHashMap<>());
                for (FamousEntity entity : entities) {
                    byId.putIfAbsent(entity.wikidataId(), entity);
                }
            });
        }
        Map<String, List<FamousEntity>> result = new LinkedHashMap<>();
        merged.forEach((form, entities) -> result.put(form, List.copyOf(entities.values())));
        return Map.copyOf(result);
    }
}
