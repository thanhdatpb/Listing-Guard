package com.thanhdatpb.listingguard.trademark;

import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The Nice classes of a stored listing, determined by the caller from the listing and its project (ADR-082 §1.2). Not part
 * of a {@code /api/v1} request, which names a {@code product_type} of the ruleset instead.
 *
 * @param classes one or more Nice classes (1 to 45), ascending
 * @param source  where they came from
 */
public record ListingClasses(List<Integer> classes, Source source) {

    public enum Source {
        PRODUCT_TYPE, PROJECT_DEFAULT
    }

    public ListingClasses {
        classes = List.copyOf(new TreeSet<>(classes));
        if (classes.isEmpty() || classes.get(0) < 1 || classes.get(classes.size() - 1) > 45) {
            throw new IllegalArgumentException("Listing classes are one or more Nice classes from 1 to 45");
        }
    }

    /**
     * The one way the classes of a listing are determined: the product type of its template when the ruleset's table has
     * it, otherwise the default of its project, otherwise nothing (and then no finding is lowered for want of classes).
     */
    public static Optional<ListingClasses> resolve(NoiseReduction rules, String marketplace, String productType,
                                                   Set<Integer> projectDefault) {
        if (!rules.declared()) {
            return Optional.empty();
        }
        Optional<ListingClasses> declared = rules.classesOf(marketplace, productType)
                .map(classes -> new ListingClasses(classes, Source.PRODUCT_TYPE));
        if (declared.isPresent() || projectDefault.isEmpty()) {
            return declared;
        }
        return Optional.of(new ListingClasses(List.copyOf(projectDefault), Source.PROJECT_DEFAULT));
    }

    /** The value that enters a check's fingerprint: the classes only, so the source of the same classes changes nothing. */
    public String fingerprintValue() {
        return classes.stream().map(String::valueOf).collect(Collectors.joining(","));
    }
}
