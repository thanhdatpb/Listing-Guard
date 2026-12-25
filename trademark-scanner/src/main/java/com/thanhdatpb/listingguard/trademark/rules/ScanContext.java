package com.thanhdatpb.listingguard.trademark.rules;

import com.thanhdatpb.listingguard.trademark.CanonicalInput;
import com.thanhdatpb.listingguard.trademark.ListingClasses;
import java.util.HashSet;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.OrdinaryWords;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.Set;
import java.util.function.Supplier;

/**
 * What the rules of one scan share: the ruleset, the catalog and the normalized fields. The catalog is asked at most
 * once per kind of lookup, however many rules read the result, and a failed lookup fails every rule that needs it.
 */
public final class ScanContext {

    private final TrademarkRuleset ruleset;
    private final TrademarkCatalog catalog;
    private final List<NormalizedField> fields;
    private final String productType;
    private final Set<Integer> productClasses;
    private final Memo<List<CatalogHits.Hit>> exact;
    private final Memo<List<CatalogHits.Hit>> fuzzy;

    private final ListingClasses listingClasses;
    private final Set<String> brandWords;
    /** The words of the brand and of the shop name, each as it stands. */
    private final List<List<String>> ownBrand;
    private final Set<String> watched;
    /** The words of every watched mark: never ordinary only because the catalog holds them often (ADR-134). */
    private final Set<String> watchedWords;
    /** The words the served catalog makes ordinary (ADR-134); empty without them. */
    private final Set<String> catalogCommon;
    /** The words that many marks of several words of the served catalog hold, of every list too (ADR-138); null while nobody counted them. */
    private final Set<String> manyMarks;
    private final boolean printed;
    private final Memo<List<List<String>>> beside;

    private ScanContext(TrademarkRuleset ruleset, TrademarkCatalog catalog, List<NormalizedField> fields,
                        String productType, Set<Integer> productClasses, ListingClasses listingClasses,
                        Set<String> brandWords, List<List<String>> ownBrand, Set<String> watched, boolean printed, Supplier<List<List<String>>> beside,
                        Set<String> catalogCommon, Set<String> manyMarks) {
        this.ruleset = ruleset;
        this.catalog = catalog;
        this.fields = List.copyOf(fields);
        this.productType = productType;
        this.listingClasses = listingClasses;
        this.brandWords = Set.copyOf(brandWords);
        this.ownBrand = List.copyOf(ownBrand);
        this.watched = Set.copyOf(watched);
        this.watchedWords = watched.stream().flatMap(mark -> Stream.of(mark.split(" "))).collect(Collectors.toUnmodifiableSet());
        this.catalogCommon = catalogCommon;
        this.manyMarks = manyMarks;
        this.printed = printed;
        this.beside = new Memo<>(beside);
        if (productClasses == null && listingClasses != null) {
            productClasses = new HashSet<>(listingClasses.classes());
        }
        this.productClasses = productClasses == null ? null : Set.copyOf(productClasses);
        this.exact = new Memo<>(() -> CatalogHits.exact(this));
        this.fuzzy = new Memo<>(() -> CatalogHits.fuzzy(this));
    }

    /** A scan with no product type. */
    public static ScanContext create(TrademarkRuleset ruleset, TrademarkCatalog catalog, TextNormalizer normalizer,
                                     CanonicalInput canonical) {
        return create(ruleset, catalog, normalizer, canonical, null, null);
    }

    /**
     * Normalizes the fields the ruleset scans, in canonical order. {@code productType} and its Nice classes come from
     * the ruleset and are both null when the request named no product type; the caller has already checked that the
     * ruleset declares the type.
     */
    public static ScanContext create(TrademarkRuleset ruleset, TrademarkCatalog catalog, TextNormalizer normalizer,
                                     CanonicalInput canonical, String productType, Set<Integer> productClasses) {
        return create(ruleset, catalog, normalizer, canonical, productType, productClasses, null, Set.of());
    }

    /**
     * @param listing the classes determined for a stored listing (ADR-082), null when none are; they stand for the
     *                product classes when the request named no product type
     * @param watched the match forms of the watchlist's marks and aliases: a catalog mark among them is never lowered
     *                as a common word
     */
    public static ScanContext create(TrademarkRuleset ruleset, TrademarkCatalog catalog, TextNormalizer normalizer,
                                     CanonicalInput canonical, String productType, Set<Integer> productClasses,
                                     ListingClasses listing, Set<String> watched) {
        return create(ruleset, catalog, normalizer, canonical, productType, productClasses, listing, watched, false, List.of());
    }

    /**
     * @param printed the text is printed on the product, so the ruleset's {@code printed_text} section applies (ADR-114)
     * @param beside  the other texts of the same listing or design (ADR-122): not scanned, a cue of a phrase or a name may stand there
     */
    public static ScanContext create(TrademarkRuleset ruleset, TrademarkCatalog catalog, TextNormalizer normalizer,
                                     CanonicalInput canonical, String productType, Set<Integer> productClasses,
                                     ListingClasses listing, Set<String> watched, boolean printed, Collection<String> beside) {
        return create(ruleset, catalog, normalizer, canonical, productType, productClasses, listing, watched, printed, beside, Set.of(), null);
    }

    /**
     * @param catalogCommon the words that many marks of several words of the served catalog hold, less every list's (ADR-134); not copied
     * @param manyMarks     those words with every list's, at the count of the list of ADR-138; null while nobody counted them; not copied
     */
    public static ScanContext create(TrademarkRuleset ruleset, TrademarkCatalog catalog, TextNormalizer normalizer,
                                     CanonicalInput canonical, String productType, Set<Integer> productClasses,
                                     ListingClasses listing, Set<String> watched, boolean printed, Collection<String> beside, Set<String> catalogCommon,
                                     Set<String> manyMarks) {
        List<NormalizedField> fields = new ArrayList<>();
        Set<String> brandWords = new HashSet<>();
        List<List<String>> ownBrand = new ArrayList<>();
        for (CanonicalInput.Field field : canonical.fields()) {
            if (isScanned(ruleset, field.name())) {
                fields.add(new NormalizedField(field.name(), field.text(), normalizer.tokenize(field.text())));
            }
            if (ruleset.noise().declared() && (field.name().equals("brand") || field.name().equals("shop_name"))) {
                List<String> words = normalizer.tokenTexts(field.text());
                brandWords.addAll(words);
                ownBrand.add(words);
            }
        }
        boolean applies = ruleset.noise().declared() && productType == null;
        return new ScanContext(ruleset, catalog, fields, productType, productClasses, applies ? listing : null, brandWords,
                ownBrand, watched, printed, () -> beside.stream().map(normalizer::tokenTexts).toList(), catalogCommon, manyMarks);
    }

    /**
     * A word that says nothing about a brand: by the ruleset's lists, or because many marks of several words of the served catalog hold it (ADR-134) and no list
     * of names and no watched mark does.
     */
    boolean ordinary(String word) {
        OrdinaryWords ordinary = ruleset.ordinaryWords();
        return ordinary.isOrdinary(word) || catalogCommon.contains(word) && !ordinary.brandWords().contains(word) && !watchedWords.contains(word);
    }

    /** An ordinary word that says something, as {@link OrdinaryWords#carriesMeaning}. */
    boolean carriesMeaning(String word) {
        return ordinary(word) && ruleset.ordinaryWords().says(word);
    }

    /** The determined classes of a stored listing; null for a request with a product type or without classes. */
    ListingClasses listingClasses() {
        return listingClasses;
    }

    /** Whether the text is printed on the product (ADR-114). */
    boolean printed() {
        return printed;
    }

    /** The words the list of ADR-138 counts as everyday because many marks hold them; null while nobody counted them. */
    Set<String> manyMarks() {
        return manyMarks;
    }

    /** The tokens of the other texts of the same listing or design, read only when a rule asks for them. */
    List<List<String>> beside() {
        return beside.get();
    }

    /** Whether the word stands in the listing's brand or shop name. */
    boolean inBrand(String word) {
        return brandWords.contains(word);
    }

    boolean watched(String mark) {
        return watched.contains(mark);
    }

    private static boolean isScanned(TrademarkRuleset ruleset, String fieldName) {
        for (String scan : ruleset.matching().scanFields()) {
            if (scan.equals(fieldName) || fieldName.startsWith(scan + "[")) {
                return true;
            }
        }
        return false;
    }

    public TrademarkRuleset ruleset() {
        return ruleset;
    }

    public TrademarkCatalog catalog() {
        return catalog;
    }

    /** The scanned fields in canonical order. */
    public List<NormalizedField> fields() {
        return fields;
    }

    /** The product type the request named, or null. */
    public String productType() {
        return productType;
    }

    /** The Nice classes of the product type, or null when the request named none. */
    public Set<Integer> productClasses() {
        return productClasses;
    }

    public NormalizedField field(String name) {
        return fields.stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow();
    }

    /** The same bounded forms and fuzzy eligibility the rules themselves use. */
    public Stream<String> lookupForms(boolean fuzzyOnly) {
        return CatalogHits.grams(this, fuzzyOnly).stream()
                .filter(gram -> !fuzzyOnly || CatalogHits.fuzzyEligible(ruleset.matching(), gram.text()) && comparedFuzzily(gram))
                .map(CatalogHits.Gram::text);
    }

    /**
     * Whether a run of words goes to the similar search. A ruleset with {@code similar_search_min_letters} (ADR-131) sends only a run that holds a word of that
     * many letters that is not ordinary, and none that stands in the listing's own brand or shop name; without the key every run goes.
     */
    boolean comparedFuzzily(CatalogHits.Gram gram) {
        OrdinaryWords ordinary = ruleset.ordinaryWords();
        int min = ordinary.similarSearchMinLetters();
        if (min == 0) {
            return true;
        }
        List<String> words = gram.field().tokens().subList(gram.from(), gram.to() + 1).stream().map(Token::text).toList();
        return words.stream().anyMatch(word -> word.codePointCount(0, word.length()) >= min && !ordinary.isOrdinary(word))
                && ownBrand.stream().noneMatch(brand -> Collections.indexOfSubList(brand, words) >= 0);
    }

    List<CatalogHits.Hit> exactHits() {
        return exact.get();
    }

    List<CatalogHits.Hit> fuzzyHits() {
        return fuzzy.get();
    }

    /** The canonical text of a span, cut to the ruleset's evidence limit without splitting a surrogate pair. */
    public String snippet(NormalizedField field, int start, int end) {
        int limit = ruleset.matching().maxSnippetChars();
        int cut = Math.min(end, start + limit);
        if (cut < end && cut > start && Character.isHighSurrogate(field.text().charAt(cut - 1))) {
            cut--;
        }
        return field.text().substring(start, cut);
    }

    /** Runs a lookup once and, if it failed, fails again with the same exception for every caller. */
    private static final class Memo<T> {
        private final Supplier<T> supplier;
        private T value;
        private RuntimeException failure;
        private boolean done;

        Memo(Supplier<T> supplier) {
            this.supplier = supplier;
        }

        T get() {
            if (!done) {
                done = true;
                try {
                    value = supplier.get();
                } catch (RuntimeException e) {
                    failure = e;
                }
            }
            if (failure != null) {
                throw failure;
            }
            return value;
        }
    }
}
