package com.thanhdatpb.listingguard.trademark.catalog;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Adapts the packaged famous-entity snapshot to the scorer's read-only signal port. */
public final class FamousEntitySignalLookup implements RiskSignalLookup {

    private final FamousEntityLookup famousEntityLookup;
    private final String version;

    public FamousEntitySignalLookup(FamousEntityLookup famousEntityLookup, String version) {
        this.famousEntityLookup = Objects.requireNonNull(famousEntityLookup, "famousEntityLookup");
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("version must be non-blank");
        }
        this.version = version;
    }

    @Override
    public String bundleVersion() {
        return version;
    }

    @Override
    public Map<String, MarkBundleSignals> findSignals(Collection<String> normalizedMarks) {
        if (normalizedMarks == null || normalizedMarks.isEmpty()) {
            return Map.of();
        }
        Map<String, List<FamousEntity>> matches = famousEntityLookup.findByNormalizedForms(normalizedMarks);
        Map<String, MarkBundleSignals> signals = new LinkedHashMap<>();
        for (String form : new LinkedHashSet<>(normalizedMarks)) {
            if (form == null || form.isEmpty()) {
                continue;
            }
            List<FamousEntity> entities = matches.getOrDefault(form, List.of());
            if (!entities.isEmpty()) {
                signals.put(form, new MarkBundleSignals(null, null, null, null, null, null, null, null,
                        entities.getFirst()));
            }
        }
        return Map.copyOf(signals);
    }
}
