package com.thanhdatpb.listingguard.trademark.catalog;

import java.util.List;

/** Famous entity from the Wikidata CC0 bundle (ADR-093 section 3). Proves fame, never a trademark registration. */
public record FamousEntity(
        String wikidataId,
        String label,
        String normalizedLabel,
        List<String> aliases,
        List<String> normalizedAliases,
        Kind kind,
        String bundleVersion) {

    public enum Kind {
        BRAND,
        CHARACTER,
        FRANCHISE,
        SPORTS_TEAM,
        CELEBRITY
    }

    public FamousEntity {
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
        normalizedAliases = normalizedAliases == null ? List.of() : List.copyOf(normalizedAliases);
    }

    public boolean matchesNormalized(String normalized) {
        if (normalized == null || normalized.isEmpty()) {
            return false;
        }
        return normalized.equals(normalizedLabel) || normalizedAliases.contains(normalized);
    }
}
