package com.thanhdatpb.listingguard.trademark;

import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The Nice classes of a stored listing, determined by the caller from the listing and its project (ADR-082 §1.2), or of a design whose maker named its product
 * (ADR-134). Not part of a {@code /api/v1} request, which names a {@code product_type} of the ruleset instead.
 *
 * @param classes one or more Nice classes (1 to 45), ascending
 * @param source  where they came from
 */
public record ListingClasses(List<Integer> classes, Source source) {

    public enum Source {
        /** The product type of the listing's template. */
        PRODUCT_TYPE,
        /** The listing's category (an Etsy listing has one and no product type). */
        CATEGORY,
        PROJECT_DEFAULT,
        /** The one kind of product the title names. */
        TITLE_NOUN,
        /** The product a person chose for a design. */
        CHOSEN
    }

    /**
     * What a listing says about its product.
     *
     * @param productType the product type of its template (Amazon), null when it has none
     * @param category    its category (Etsy), null when it has none
     * @param title       its title
     */
    public record Product(String productType, String category, String title) {
    }

    public ListingClasses {
        classes = List.copyOf(new TreeSet<>(classes));
        if (classes.isEmpty() || classes.get(0) < 1 || classes.get(classes.size() - 1) > 45) {
            throw new IllegalArgumentException("Listing classes are one or more Nice classes from 1 to 45");
        }
    }

    /** {@link #resolve(NoiseReduction, String, Product, Set)} of a listing that says one thing about its product, the value of its template. */
    public static Optional<ListingClasses> resolve(NoiseReduction rules, String marketplace, String productType,
                                                   Set<Integer> projectDefault) {
        return resolve(rules, marketplace, new Product(productType, productType, null), projectDefault);
    }

    /**
     * The one way the classes of a listing are determined: the value of its template when the ruleset's table has it, otherwise its category, otherwise the
     * default of its project, otherwise the one kind of product its title names, otherwise nothing (and then no finding is lowered for want of classes). The
     * value of the template is the category for Etsy and the product type for Amazon. The category and the title count only with a ruleset that has them
     * (ADR-134).
     */
    public static Optional<ListingClasses> resolve(NoiseReduction rules, String marketplace, Product product, Set<Integer> projectDefault) {
        if (!rules.declared()) {
            return Optional.empty();
        }
        String template = "ETSY".equalsIgnoreCase(marketplace) ? product.category() : product.productType();
        Optional<ListingClasses> found = rules.classesOf(marketplace, template).map(classes -> new ListingClasses(classes, Source.PRODUCT_TYPE))
                .or(() -> rules.hints().ofCategory(marketplace, product.category()).map(classes -> new ListingClasses(classes, Source.CATEGORY)));
        if (found.isPresent()) {
            return found;
        }
        if (!projectDefault.isEmpty()) {
            return Optional.of(new ListingClasses(List.copyOf(projectDefault), Source.PROJECT_DEFAULT));
        }
        return rules.hints().ofTitle(product.title()).map(classes -> new ListingClasses(classes, Source.TITLE_NOUN));
    }

    /** The value that enters a check's fingerprint: the classes only, so the source of the same classes changes nothing. */
    public String fingerprintValue() {
        return classes.stream().map(String::valueOf).collect(Collectors.joining(","));
    }
}
