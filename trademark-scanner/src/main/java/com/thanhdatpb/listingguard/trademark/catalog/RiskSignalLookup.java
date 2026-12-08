package com.thanhdatpb.listingguard.trademark.catalog;

import java.util.Collection;
import java.util.Map;

/** Lookup port supplying enriched bundle signals ({@code tm_text_stats}, {@code tm_owner_stats}, {@code tm_disclaimer}, {@code famous_entity}) for normalized marks. */
public interface RiskSignalLookup {

    RiskSignalLookup EMPTY = new RiskSignalLookup() {
        @Override
        public String bundleVersion() {
            return null;
        }

        @Override
        public Map<String, MarkBundleSignals> findSignals(Collection<String> normalizedMarks) {
            return Map.of();
        }
    };

    /** Bundle version identifier or null when no bundle is active. */
    String bundleVersion();

    /** Returns bundle signals keyed by normalized mark text. */
    Map<String, MarkBundleSignals> findSignals(Collection<String> normalizedMarks);
}
