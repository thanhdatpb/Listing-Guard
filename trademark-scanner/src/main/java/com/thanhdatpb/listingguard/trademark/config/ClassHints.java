package com.thanhdatpb.listingguard.trademark.config;

import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What a listing says about its product beside the product type of its template, and where those classes reach (ADR-134): the category of the listing (an Etsy
 * listing has one and no product type), the product noun of its title, and the text printed on the product. All optional in the section
 * {@code noise_reduction}, so a ruleset published before them keeps its behaviour. The words are match forms; a plural counts as its singular.
 *
 * @param categories   marketplace (upper case) to the words of a part of a category, to Nice classes
 * @param titleNouns   the product nouns of a title, to the Nice classes of the product; empty classes: a product the table gives none, which still counts as named
 * @param printedText  whether the text printed on a stored listing is checked with the listing's classes, and a design may name its product
 * @param fromCategory how a note says the classes came from the listing's category
 * @param fromTitle    how a note says the classes came from the product noun of the title
 * @param fromChoice   how a note says the person chose the product of a design
 * @param normalizer   the normalizer of the ruleset; null in {@link #NONE}
 */
public record ClassHints(Map<String, Map<String, List<Integer>>> categories, Map<String, List<Integer>> titleNouns, boolean printedText,
                         String fromCategory, String fromTitle, String fromChoice, TextNormalizer normalizer) {

    public static final ClassHints NONE = new ClassHints(Map.of(), Map.of(), false, "", "", "", null);

    /** The levels of a category path, from the marketplace's export of it: "Clothing > Tops", "Clothing | Tops". */
    private static final String PATH = "[>/|»›]";
    /** The most words of a product noun. */
    private static final int NOUN_WORDS = 3;

    public ClassHints {
        categories = Map.copyOf(categories);
        titleNouns = Map.copyOf(titleNouns);
    }

    /**
     * The classes of a listing's category: each part of its path from the last one up, first as a whole and then by its last word ("Unisex Kids' Clothing"
     * reads as clothing). Empty when no part has classes, the marketplace has no table or there is no category.
     */
    public Optional<List<Integer>> ofCategory(String marketplace, String category) {
        if (marketplace == null || category == null || category.isBlank()) {
            return Optional.empty();
        }
        Map<String, List<Integer>> words = categories.get(NoiseReduction.upper(marketplace));
        if (words == null) {
            return Optional.empty();
        }
        String[] parts = category.split(PATH);
        for (int i = parts.length - 1; i >= 0; i--) {
            List<String> tokens = normalizer.tokenTexts(parts[i]);
            if (tokens.isEmpty()) {
                continue;
            }
            List<Integer> classes = words.get(String.join(" ", tokens));
            if (classes == null) {
                classes = words.get(tokens.get(tokens.size() - 1));
            }
            if (classes != null) {
                return Optional.of(classes);
            }
        }
        return Optional.empty();
    }

    /**
     * The classes of the one kind of product the title names by its nouns: the longest noun at each place, and a noun is read once. Empty when the title names
     * none, two kinds with different classes, or a product without classes (also beside one with classes).
     */
    public Optional<List<Integer>> ofTitle(String title) {
        if (titleNouns.isEmpty() || title == null || title.isBlank()) {
            return Optional.empty();
        }
        List<String> tokens = normalizer.tokenTexts(title);
        Set<List<Integer>> kinds = new LinkedHashSet<>();
        for (int start = 0; start < tokens.size(); ) {
            int read = 1;
            for (int words = Math.min(NOUN_WORDS, tokens.size() - start); words > 0; words--) {
                List<Integer> classes = titleNouns.get(String.join(" ", tokens.subList(start, start + words)));
                if (classes != null) {
                    kinds.add(classes);
                    read = words;
                    break;
                }
            }
            start += read;
        }
        if (kinds.size() != 1) {
            return Optional.empty();
        }
        return kinds.stream().filter(classes -> !classes.isEmpty()).findFirst();
    }
}
