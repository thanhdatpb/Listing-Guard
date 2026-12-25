package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Words written almost like a famous brand (ADR-131), whatever the class: the brands are those of the list the ruleset names. A word that is ordinary is never
 * compared, so a word of a dictionary does not read as a misspelled brand, and a brand written as it is read is left to the other rules.
 *
 * <p>Seen as a misspelling: single letters in a row that spell the brand (N I K E, N.I.K.E); a digit or symbol written for a letter, at the end of a word too
 * (Nik3); z for s (Vanz); two neighbouring letters swapped (Nkie); one letter doubled (Pumma); and, for a brand of six letters or more, one letter replaced, added
 * or missing (Samsumg). Apart from the digits, the first letter is the brand's own, and a plural of the brand is not a misspelling.
 */
public final class MisspelledBrands {

    /** The shortest brand that is compared: below it, too many words are one letter apart. */
    static final int MIN_BRAND_LETTERS = 4;
    /** From this length a replaced, added or missing letter counts too. */
    static final int MIN_EDIT_LETTERS = 6;
    private static final int MIN_DELETED_FORM = 5;
    private static final int MIN_SPELLED_LETTERS = 3;

    /** A digit or symbol and the letters it is written for. */
    private static final Map<Character, String> LEET = Map.of('0', "o", '1', "il", '3', "e", '4', "a", '5', "s", '7', "t", '8', "b", '@', "a", '$', "s", '!', "i");

    /**
     * @param start        first token of the misspelling in its text
     * @param endExclusive the token after the last one
     * @param brand        the brand as the list writes it
     */
    public record Match(int text, int start, int endExclusive, String brand) {
    }

    private record Brand(String name, String joined, int words) {
    }

    private final Map<Character, List<Brand>> byFirstLetter = new HashMap<>();
    private final Map<String, String> spelled = new HashMap<>();
    /** The brands as written, joined: such a word is no misspelling. */
    private final Set<String> written = new LinkedHashSet<>();
    private final Predicate<String> ordinary;
    private final int longest;

    /**
     * @param brands   the brands as their list writes them
     * @param ordinary whether one word in match form says nothing about a brand
     */
    public MisspelledBrands(Collection<String> brands, TextNormalizer normalizer, Predicate<String> ordinary) {
        this.ordinary = ordinary;
        int words = 1;
        for (String name : brands) {
            List<String> tokens = normalizer.tokenTexts(name);
            String joined = String.join("", tokens);
            if (joined.length() < MIN_BRAND_LETTERS) {
                continue;
            }
            written.add(joined);
            spelled.put(joined, name);
            byFirstLetter.computeIfAbsent(joined.charAt(0), letter -> new ArrayList<>()).add(new Brand(name, joined, tokens.size()));
            words = Math.max(words, tokens.size());
        }
        this.longest = words;
    }

    /** @param texts the normalized tokens of each field */
    public List<Match> find(List<List<String>> texts) {
        List<Match> found = new ArrayList<>();
        for (int text = 0; text < texts.size(); text++) {
            List<String> tokens = texts.get(text);
            spelledOut(tokens, text, found);
            for (int start = 0; start < tokens.size(); start++) {
                for (int end = start + 1; end <= tokens.size() && end - start <= longest; end++) {
                    Brand brand = near(tokens.subList(start, end));
                    if (brand != null) {
                        found.add(new Match(text, start, end, brand.name()));
                    }
                }
            }
        }
        return found;
    }

    private void spelledOut(List<String> tokens, int text, List<Match> found) {
        int start = 0;
        while (start < tokens.size()) {
            int end = start;
            while (end < tokens.size() && isOneLetter(tokens.get(end))) {
                end++;
            }
            if (end - start >= MIN_SPELLED_LETTERS) {
                String name = spelled.get(String.join("", tokens.subList(start, end)));
                if (name != null) {
                    found.add(new Match(text, start, end, name));
                }
            }
            start = Math.max(end, start + 1);
        }
    }

    private static boolean isOneLetter(String token) {
        return token.length() == 1 && Character.isLetter(token.charAt(0));
    }

    /** The brand these words misspell, or null. A brand of as many words is compared, and one word with every brand written together. */
    private Brand near(List<String> words) {
        boolean meaningful = false;
        for (String word : words) {
            if (words.size() > 1 && word.length() < 2) {
                return null;
            }
            meaningful = meaningful || word.length() >= (words.size() > 1 ? 3 : 1) && !ordinary.test(word);
        }
        if (!meaningful) {
            return null;
        }
        String form = String.join("", words);
        if (form.length() < MIN_BRAND_LETTERS || written.contains(form)) {
            return null;
        }
        for (char first : firstLetters(form.charAt(0))) {
            for (Brand brand : byFirstLetter.getOrDefault(first, List.of())) {
                if ((words.size() == 1 || words.size() == brand.words()) && misspells(form, brand.joined())) {
                    return brand;
                }
            }
        }
        return null;
    }

    /** The letters the first character stands for: itself, or those a digit is written for. */
    private static char[] firstLetters(char first) {
        return LEET.getOrDefault(first, String.valueOf(first)).toCharArray();
    }

    static boolean misspells(String form, String brand) {
        if (form.equals(brand) || form.equals(brand + "s") || brand.equals(form + "s") || Math.abs(form.length() - brand.length()) > 1) {
            return false;
        }
        if (digitsForLetters(form, brand) || form.indexOf('z') >= 0 && form.replace('z', 's').equals(brand)) {
            return true;
        }
        if (form.charAt(0) != brand.charAt(0)) {
            return false;
        }
        if (form.length() == brand.length()) {
            return swapped(form, brand) || brand.length() >= MIN_EDIT_LETTERS && differences(form, brand) == 1;
        }
        boolean added = form.length() > brand.length();
        String shorter = added ? brand : form;
        String longer = added ? form : brand;
        int at = 0;
        while (at < shorter.length() && shorter.charAt(at) == longer.charAt(at)) {
            at++;
        }
        if (!shorter.substring(at).equals(longer.substring(at + 1))) {
            return false;
        }
        if (added) {
            boolean doubled = at > 0 && longer.charAt(at) == longer.charAt(at - 1) || at + 1 < longer.length() && longer.charAt(at) == longer.charAt(at + 1);
            return doubled || brand.length() >= MIN_EDIT_LETTERS;
        }
        return brand.length() >= MIN_EDIT_LETTERS && form.length() >= MIN_DELETED_FORM;
    }

    /** Every digit or symbol of the form is written for the brand's letter in its place, and the rest is the brand's. */
    private static boolean digitsForLetters(String form, String brand) {
        if (form.length() != brand.length()) {
            return false;
        }
        int replaced = 0;
        for (int i = 0; i < form.length(); i++) {
            char written = form.charAt(i);
            if (written == brand.charAt(i)) {
                continue;
            }
            String letters = LEET.get(written);
            if (letters == null || letters.indexOf(brand.charAt(i)) < 0) {
                return false;
            }
            replaced++;
        }
        return replaced > 0 && replaced < form.length() - 1;
    }

    private static boolean swapped(String form, String brand) {
        int first = 0;
        while (first < form.length() && form.charAt(first) == brand.charAt(first)) {
            first++;
        }
        return first + 1 < form.length() && form.charAt(first) == brand.charAt(first + 1) && form.charAt(first + 1) == brand.charAt(first)
                && form.substring(first + 2).equals(brand.substring(first + 2));
    }

    private static int differences(String form, String brand) {
        int count = 0;
        for (int i = 0; i < form.length(); i++) {
            count += form.charAt(i) == brand.charAt(i) ? 0 : 1;
        }
        return count;
    }
}
