package com.thanhdatpb.listingguard.trademark.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * The optional {@code noise_reduction} section of a ruleset (ADR-082 §1). The list of common words is too long for the
 * ruleset and is not committed: the section names its version and SHA-256, which are part of the ruleset's content hash,
 * and the words are attached after loading with {@link #withWords}. Without them no finding is lowered as a common word.
 *
 * @param listVersion          name of the word list; null in a ruleset without the section ({@link #NONE})
 * @param listSha256           SHA-256 of the list in its canonical form: the words sorted, one a line, each line ended by LF
 * @param protectedWords       words that are never lowered, in the catalog's match form
 * @param exemptFields         fields in which a finding is lowered by no product class and no common word
 * @param templateProductTypes marketplace (upper case) to product type of a template (upper case) to Nice classes
 * @param wordNote             explanation of a finding lowered as a common word
 * @param classNote            explanation of a finding lowered because the mark is outside the listing's Nice classes
 * @param productTypeWordNote  explanation of a finding lowered because the common word names the listing's own product type (FP-1, ADR-088); empty when the ruleset does not declare the rule, and then the rule never fires
 * @param fromProductType      how a note says the classes came from the listing's product type
 * @param fromProjectDefault   how a note says the classes are the project's default
 * @param hints                what a listing says about its product beside the product type of its template (ADR-134); {@link ClassHints#NONE} without the keys
 * @param words                the loaded list; empty until {@link #withWords}
 */
public record NoiseReduction(String listVersion, String listSha256, Set<String> protectedWords, List<String> exemptFields,
                             Map<String, Map<String, List<Integer>>> templateProductTypes, String wordNote, String classNote,
                             String productTypeWordNote, String fromProductType, String fromProjectDefault, ClassHints hints, Set<String> words) {

    public static final NoiseReduction NONE =
            new NoiseReduction(null, null, Set.of(), List.of(), Map.of(), "", "", "", "", "", ClassHints.NONE, Set.of());

    public NoiseReduction {
        protectedWords = Set.copyOf(protectedWords);
        exemptFields = List.copyOf(exemptFields);
        Map<String, Map<String, List<Integer>>> copy = new LinkedHashMap<>();
        templateProductTypes.forEach((marketplace, types) -> copy.put(marketplace, Map.copyOf(types)));
        templateProductTypes = Map.copyOf(copy);
        words = Set.copyOf(words);
    }

    /** Whether the ruleset has the section. */
    public boolean declared() {
        return listVersion != null;
    }

    /** Whether the word may be lowered: it is in the loaded list and not protected. */
    public boolean isCommon(String word) {
        return words.contains(word) && !protectedWords.contains(word);
    }

    /** @param field a field path such as {@code title} or {@code tags[2]} */
    public boolean exempts(String field) {
        int bracket = field.indexOf('[');
        return exemptFields.contains(bracket < 0 ? field : field.substring(0, bracket));
    }

    /** The Nice classes of the product type a listing's template declares, when the table has it. Case and outer space do not matter. */
    public Optional<List<Integer>> classesOf(String marketplace, String productType) {
        if (marketplace == null || productType == null || productType.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(templateProductTypes.getOrDefault(upper(marketplace), Map.of()).get(upper(productType)));
    }

    static String upper(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }

    /** SHA-256 of a word list in the canonical form. */
    public static String sha256Of(Set<String> words) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String word : new TreeSet<>(words)) {
                digest.update(word.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @throws TrademarkRulesetException when the ruleset has no section, or the words are not the list it names */
    NoiseReduction withWords(Set<String> loaded) {
        if (!declared()) {
            throw new TrademarkRulesetException("The ruleset has no noise_reduction section: it takes no word list");
        }
        String found = sha256Of(loaded);
        if (!found.equals(listSha256)) {
            throw new TrademarkRulesetException("The common word list " + listVersion + " has " + loaded.size()
                    + " words with SHA-256 " + found + "; the ruleset names " + listSha256);
        }
        return new NoiseReduction(listVersion, listSha256, protectedWords, exemptFields, templateProductTypes, wordNote,
                classNote, productTypeWordNote, fromProductType, fromProjectDefault, hints, loaded);
    }
}
