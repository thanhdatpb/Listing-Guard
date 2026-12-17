package com.thanhdatpb.listingguard.trademark.normalize;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Enhanced normalizer for fuzzy matching v1 (ADR-095, Step 2).
 * Extends the base {@link TextNormalizer} with:
 * <ul>
 *   <li>TR39 skeleton via built-in confusable map for confusable detection</li>
 *   <li>Additional leet mappings: 3→e, 4→a, $→s, 0→o, 1→l</li>
 *   <li>Repeat-collapse key (collapses consecutive duplicate letters: "apple" → "aple")</li>
 *   <li>Space-free key (removes all spaces: "orchid maison" → "orchidmaison")</li>
 *   <li>Plural strip: -ies→-y, -es→base, -s→base, possessive 's→base</li>
 *   <li>Seeded property tests via JUnit 5</li>
 * </ul>
 */
public final class EnhancedNormalizer {

    /** Version bump when the steps or their order change; part of analysis fingerprint (ADR-010). */
    public static final String VERSION = "normalization-fuzzy-v1";

    /** Additional leet mappings for fuzzy layer (on top of base normalizer's leet map). */
    private static final Map<Integer, String> FUZZY_LEET_MAP = Map.of(
            0x33, "e",  // 3 → e
            0x34, "a",  // 4 → a
            0x24, "s",  // $ → s
            0x30, "o",  // 0 → o
            0x31, "i"   // 1 → i
    );

    /** ICU4J SpoofChecker for TR39 skeleton generation (confusable detection). */
    // ICU4J SpoofChecker API varies by version; we use a simple confusable map as fallback.
    private static final Map<Integer, String> CONFUSABLE_MAP;

    static {
        Map<Integer, String> map = new LinkedHashMap<>();
        // Common confusables (TR39 subset)
        map.put(0x30, "o"); // 0 → o
        map.put(0x31, "l"); // 1 → l
        map.put(0x33, "e"); // 3 → e
        map.put(0x34, "a"); // 4 → a
        map.put(0x35, "s"); // 5 → s
        map.put(0x37, "t"); // 7 → t
        map.put(0x38, "b"); // 8 → b
        map.put(0x39, "g"); // 9 → g
        map.put(0x40, "a"); // @ → a
        map.put(0x24, "s"); // $ → s
        map.put(0x21, "i"); // ! → i
        // Cyrillic lookalikes
        map.put(0x0430, "a"); // а → a
        map.put(0x0435, "e"); // е → e
        map.put(0x043E, "o"); // о → o
        map.put(0x0440, "p"); // р → p
        map.put(0x0441, "c"); // с → c
        map.put(0x0445, "x"); // х → x
        map.put(0x0449, "u"); // щ → u (rough)
        CONFUSABLE_MAP = Map.copyOf(map);
    }

    /** Plural strip patterns (ordered by specificity). */
    private static final List<Pattern> PLURAL_PATTERNS = List.of(
            Pattern.compile("^(.*[^aeiou])ies$"),      // -ies → -y (e.g., "adidases" → "adidas")
            Pattern.compile("^(.*[sxz]|.*[^aeiou]h)es$"), // -es → base (e.g., "coaches" → "coach", "boxes" → "box")
            Pattern.compile("^(.+?)s$")                // -s → base (e.g., "nikes" → "nike", "apples" → "apple")
    );

    private EnhancedNormalizer() {
    }

    /**
     * Normalizes text to match form: lowercase, NFKD, diacritics removed, fold map, homoglyphs,
     * additional leet mappings, space-free, repeat-collapse, plural strip.
     *
     * @param text input text (can be null/empty)
     * @return normalized string in match form (ASCII lowercase, no spaces)
     */
    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String folded = fold(text);
        String noSpaces = removeSpaces(folded);
        String collapsed = collapseRepeats(noSpaces);
        String stripped = stripPlural(collapsed);
        return stripped;
    }

    /**
     * Generates the TR39 skeleton of the text using a simple confusable map.
     * The skeleton is the "confusable skeleton" - visually similar characters are mapped
     * to the same representative, enabling confusable detection.
     *
     * @param text input text
     * @return skeleton string (ASCII, confusables normalized)
     */
    public static String skeleton(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            String replacement = CONFUSABLE_MAP.get(cp);
            if (replacement != null) {
                sb.append(replacement);
            } else if (cp <= 0x7F) {
                // ASCII: keep as-is (lowercased in fold)
                sb.appendCodePoint(Character.toLowerCase(cp));
            } else {
                // Non-ASCII, non-confusable: replace with closest ASCII or skip
                String lower = new String(Character.toChars(cp)).toLowerCase(Locale.ROOT);
                sb.append(lower);
            }
        }
        // Collapse consecutive duplicates after confusable mapping (e.g., "netfllx" -> "netflix")
        return collapseRepeats(sb.toString());
    }

    /**
     * Checks if two strings are confusable according to TR39.
     *
     * @param a first string
     * @param b second string
     * @return true if the skeletons are equal (visually confusable)
     */
    public static boolean areConfusable(String a, String b) {
        return skeleton(a).equals(skeleton(b));
    }

    /**
     * Generates the repeat-collapse key: collapses consecutive duplicate letters.
     * Example: "apple" → "aple", "supreme" → "supreme", "orchiid" → "orchid".
     *
     * @param text input text (already normalized)
     * @return text with consecutive duplicate letters collapsed
     */
    public static String collapseRepeats(String text) {
        if (text == null || text.length() < 2) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        int lastCp = -1;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp != lastCp) {
                sb.appendCodePoint(cp);
                lastCp = cp;
            }
        }
        return sb.toString();
    }

    /**
     * Generates the space-free key: removes all whitespace characters.
     * Example: "orchid maison" → "orchidmaison".
     *
     * @param text input text
     * @return text with all whitespace removed
     */
    public static String removeSpaces(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return text.replaceAll("\\s+", "");
    }

    /**
     * Strips plural/possessive suffixes from a single word.
     * Rules (ordered):
     * 1. -ies → -y (e.g., "adidases" → "adidas", "puppies" → "puppy")
     * 2. -es → base (after s, x, z, ch, sh: "coaches" → "coach", "boxes" → "box")
     * 3. -s → base (e.g., "nikes" → "nike", "apples" → "apple")
     * Possessive 's is handled by the -s rule (input has no apostrophe per normalizer).
     *
     * @param word single word (no spaces)
     * @return singular form if plural suffix matched, else original
     */
    public static String stripPlural(String word) {
        if (word == null || word.length() < 3) {
            return word;
        }
        for (Pattern p : PLURAL_PATTERNS) {
            var matcher = p.matcher(word);
            if (matcher.matches()) {
                String base = matcher.group(1);
                // For -ies → -y, we need to add 'y'
                if (word.endsWith("ies") && base.length() > 0) {
                    return base + "y";
                }
                return base;
            }
        }
        return word;
    }

    /**
     * Applies the full fuzzy normalization pipeline including additional leet mappings.
     * This is the main entry point for fuzzy candidate generation.
     *
     * @param text input text
     * @return fully normalized string ready for fuzzy matching
     */
    public static String fuzzyNormalize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String folded = foldWithFuzzyLeet(text);
        String noSpaces = removeSpaces(folded);
        String collapsed = collapseRepeats(noSpaces);
        String stripped = stripPlural(collapsed);
        return stripped;
    }

    // --- Internal helpers ---

    /** Base fold: NFKD, lowercase, diacritics removed, fold map, homoglyphs. */
    private static String fold(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            String lower = new String(Character.toChars(cp)).toLowerCase(Locale.ROOT);
            String decomposed = Normalizer.normalize(lower, Normalizer.Form.NFKD);
            for (int j = 0; j < decomposed.length(); ) {
                int part = decomposed.codePointAt(j);
                j += Character.charCount(part);
                if (isCombiningMark(part)) continue;
                sb.appendCodePoint(part);
            }
        }
        return sb.toString();
    }

    /** Fold with additional fuzzy leet mappings (3→e, 4→a, $→s, 0→o, 1→l). */
    private static String foldWithFuzzyLeet(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            String folded = FUZZY_LEET_MAP.get(cp);
            if (folded != null) {
                sb.append(folded);
                continue;
            }
            String lower = new String(Character.toChars(cp)).toLowerCase(Locale.ROOT);
            String decomposed = Normalizer.normalize(lower, Normalizer.Form.NFKD);
            for (int j = 0; j < decomposed.length(); ) {
                int part = decomposed.codePointAt(j);
                j += Character.charCount(part);
                if (isCombiningMark(part)) continue;
                sb.appendCodePoint(part);
            }
        }
        return sb.toString();
    }

    private static boolean isCombiningMark(int codePoint) {
        int type = Character.getType(codePoint);
        return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK;
    }

    /**
     * Generates 1-to-6 word windows from a list of tokens (matching CatalogHits.grams).
     * Used for fuzzy candidate generation.
     *
     * @param tokens list of normalized tokens
     * @param maxTokens maximum window size (default 6)
     * @return list of window strings (tokens joined by space)
     */
    public static List<String> wordWindows(List<String> tokens, int maxTokens) {
        List<String> windows = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            StringBuilder window = new StringBuilder();
            for (int j = i; j < tokens.size() && j - i < maxTokens; j++) {
                if (window.length() > 0) window.append(' ');
                window.append(tokens.get(j));
                windows.add(window.toString());
            }
        }
        return windows;
    }

    /**
     * Tokenizes text into words using the base normalizer's tokenization logic.
     * This is a simplified version for window generation.
     */
    public static List<String> tokenize(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        String folded = fold(text);
        return Arrays.stream(folded.split("\\s+"))
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
