package com.thanhdatpb.listingguard.trademark.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * The optional {@code ordinary_words} section of a ruleset (ADR-130): which words say nothing about a brand, and how a catalog hit
 * made only of them is levelled. It is read only together with {@code noise_reduction}: a level changes only while the noise
 * reduction serves the ruleset.
 *
 * <p>A word is ordinary when it is not a brand word and it is in one of the named lists, or it has at most
 * {@code maxShortLetters} letters, or it is a number (with or without a unit). The brand words are the protected words of the
 * ruleset and the famous marks: they are never ordinary. A brand word that is also an English word (shell, delta) is a level of its
 * own.
 *
 * @param words             every word of the named lists, in match form
 * @param grammarWords      the words of the lists named in {@code no_meaning_lists}: ordinary, but they do not count as a word that carries meaning
 * @param brandWords        never ordinary
 * @param englishWords      the words of the English list: a brand word among them is both a word and a brand
 * @param maxShortLetters   every word of at most this many letters is ordinary and carries no meaning
 * @param minMeaningWords   a phrase of ordinary words needs this many words that carry meaning to be more than information
 * @param highFromWords     such a phrase of this many words or more keeps "Cần sửa ngay"
 * @param prominentFields   the fields where a phrase of ordinary words reads as a brand; a text printed on the product always does
 * @param informationExamples at most this many information findings of one listing are kept as examples
 * @param notes             why a finding is lower, one sentence per case; null in {@link #NONE}
 * @param similarSearchMinLetters only a run of words that holds a word of this many letters that is not ordinary goes to the similar search (ADR-131); 0: every run
 * @param misspelledBrands  the brands whose misspelling is a finding of the rule {@code famous_name} (ADR-131), as their list writes them; empty when none
 * @param commonInCatalogMinMarks a word that stands in this many different marks of several words of the served catalog is ordinary too (ADR-134); 0: none
 */
public record OrdinaryWords(Set<String> words, Set<String> grammarWords, Set<String> brandWords, Set<String> englishWords,
                            int maxShortLetters, int minMeaningWords, int highFromWords, Set<String> prominentFields,
                            int informationExamples, Notes notes, int similarSearchMinLetters, Set<String> misspelledBrands, int commonInCatalogMinMarks) {

    /**
     * @param wordAlone      one ordinary word that is the whole printed text: "Nên xem"
     * @param commonInCatalog one word that is ordinary only because many marks of several words of the catalog hold it; empty when the ruleset has no such words
     */
    public record Notes(String word, String wordAlone, String brandWord, String phrase, String phraseInformation, String commonInCatalog) {
    }

    public static final OrdinaryWords NONE = new OrdinaryWords(Set.of(), Set.of(), Set.of(), Set.of(), 0, 0, 0, Set.of(), 0, null, 0, Set.of(), 0);

    /** A number, a size or a number with a unit: 20, 20oz, 11x14, 2xl, 1990s, 4th. */
    private static final Pattern NUMBER = Pattern.compile(
            "[0-9]+(x[0-9]+)*(st|nd|rd|th|s|x|xs|xl|xxl|oz|floz|ml|cl|l|g|kg|mg|lb|lbs|cm|mm|m|in|ft|yd|pk|pc|pcs|ct|pack|gsm)?");

    private static final Map<String, Set<String>> LISTS = new ConcurrentHashMap<>();

    public OrdinaryWords {
        words = Set.copyOf(words);
        grammarWords = Set.copyOf(grammarWords);
        brandWords = Set.copyOf(brandWords);
        englishWords = Set.copyOf(englishWords);
        prominentFields = Set.copyOf(prominentFields);
        misspelledBrands = Set.copyOf(misspelledBrands);
    }

    /** Whether the ruleset has the section. */
    public boolean declared() {
        return notes != null;
    }

    /** A protected word or famous mark that is also an ordinary English word. */
    public boolean isBrandWord(String word) {
        return brandWords.contains(word) && englishWords.contains(word);
    }

    /** @param word one word in match form */
    public boolean isOrdinary(String word) {
        return !brandWords.contains(word) && (isShort(word) || words.contains(word) || NUMBER.matcher(word).matches());
    }

    /** An ordinary word that says something: not a word of grammar, not a word about the goods, not a number or a short word. */
    public boolean carriesMeaning(String word) {
        return isOrdinary(word) && says(word);
    }

    /** Whether a word, once ordinary, says something: it is no word of grammar or about the goods, no number and not short. */
    public boolean says(String word) {
        return !isShort(word) && !grammarWords.contains(word) && !NUMBER.matcher(word).matches();
    }

    /** @param field a field path such as {@code title} or {@code tags[2]} */
    public boolean prominent(String field) {
        int bracket = field.indexOf('[');
        return prominentFields.contains(bracket < 0 ? field : field.substring(0, bracket));
    }

    private boolean isShort(String word) {
        return word.codePointCount(0, word.length()) <= maxShortLetters;
    }

    /**
     * The words of a list shipped in the scanner's jar, after checking that it is the list the ruleset names.
     *
     * @param name   the file name under {@code matching/} without {@code .txt}
     * @param sha256 SHA-256 of the words, sorted, one a line, each line ended by LF
     * @throws TrademarkRulesetException if this build holds no such list, or another one
     */
    static Set<String> list(String name, String sha256) {
        Set<String> words = LISTS.computeIfAbsent(name, OrdinaryWords::read);
        String held = NoiseReduction.sha256Of(words);
        if (!held.equals(sha256)) {
            throw new TrademarkRulesetException("ordinary_words: the list " + name + " has SHA-256 " + held + " in this build; the ruleset names " + sha256);
        }
        return words;
    }

    private static Set<String> read(String name) {
        String resource = "/matching/" + name + ".txt";
        try (InputStream in = OrdinaryWords.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new TrademarkRulesetException("ordinary_words names the list " + name + ", which this build does not hold");
            }
            Set<String> words = new LinkedHashSet<>();
            new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#")).forEach(words::add);
            return Set.copyOf(words);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + resource, e);
        }
    }
}
