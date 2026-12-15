package com.thanhdatpb.listingguard.trademark.match;

import java.util.Locale;

import org.apache.commons.codec.language.DoubleMetaphone;

/**
 * The sound-alike signal: a listing token that sounds like a mark token but is not another real word
 * (phonetic-matching.v1.md, ADR-095 Step 4).
 *
 * <p>All four conditions must hold:
 * <ol>
 *   <li>Double Metaphone equal (primary or alternate on either side), max code length 8. The blended
 *       score of the design note is not used: it fails its own examples.</li>
 *   <li>Edit distance on the visual skeleton ({@code ph -> f}, {@code ck -> k}, {@code x -> ks},
 *       {@code qu -> kw}) at most {@code max(2, len(mark token) / 3)}. The phonetic rewrites
 *       {@code z -> s} and {@code v -> f} are deliberately absent: they belong to Double Metaphone, not
 *       to the skeleton.</li>
 *   <li>The listing token is not a common English word ({@link CommonWordFilter}). This is what rejects
 *       Love/Live and Bland/Blend.</li>
 *   <li>The mark is at least four characters long. A three-letter mark ("AIR") is exact or leetspeak
 *       only; a three-letter token inside a longer multi-word mark ("KESTREL AIR") still counts.</li>
 * </ol>
 *
 * <p>Expected hits: Nyke/Nike, Kool/Cool, Fone/Phone, Adidaz/Adidas, Pepsy/Pepsi, Reebock/Reebok,
 * Hermez/Hermes, Starbux/Starbucks. Expected misses: Mike/Nike (different code), Nook/Nike (skeleton
 * distance 3), Love/Live and Bland/Blend (common words), Gucy/Gucci (codes KS and KX; left to the
 * edit-distance path).
 *
 * <p>{@link DoubleMetaphone} is not thread-safe; one instance per thread is kept.
 */
public final class SoundAlikeMatcher {

    /** Marks shorter than this are exact or leetspeak only. */
    public static final int MIN_MARK_LENGTH = 4;
    /** Above four, as the design requires; 8 keeps the whole code for long marks. */
    public static final int MAX_CODE_LENGTH = 8;

    private static final ThreadLocal<DoubleMetaphone> METAPHONE = ThreadLocal.withInitial(() -> {
        DoubleMetaphone metaphone = new DoubleMetaphone();
        metaphone.setMaxCodeLen(MAX_CODE_LENGTH);
        return metaphone;
    });

    private final CommonWordFilter commonWords;

    public SoundAlikeMatcher(CommonWordFilter commonWords) {
        this.commonWords = commonWords;
    }

    /** Whether the listing token is a sound-alike of a one-token mark under the four rules. */
    public boolean isSoundAlike(String listingToken, String markToken) {
        return isSoundAlike(listingToken, markToken, markToken == null ? 0 : markToken.length());
    }

    /**
     * Whether the listing token is a sound-alike of a mark token when the whole mark is
     * {@code markLength} characters long (spaces excluded). The minimum length is a rule about the mark,
     * not about one of its tokens: a three-letter token inside "KESTREL AIR" can be a sound-alike
     * ("aur"), while a three-letter mark ("AIR") cannot. The skeleton budget still uses the mark token's
     * own length.
     */
    public boolean isSoundAlike(String listingToken, String markToken, int markLength) {
        if (listingToken == null || markToken == null) {
            return false;
        }
        String token = listingToken.toLowerCase(Locale.ROOT);
        String mark = markToken.toLowerCase(Locale.ROOT);
        if (markLength < MIN_MARK_LENGTH) {
            return false;
        }
        if (commonWords.isCommonWord(token)) {
            return false;
        }
        if (!metaphoneEqual(token, mark)) {
            return false;
        }
        int budget = Math.max(2, mark.length() / 3);
        return distance(skeleton(token), skeleton(mark)) <= budget;
    }

    /** The visual skeleton of a token, in the order of the design note. */
    static String skeleton(String token) {
        return token.replace("ph", "f")
                .replace("ck", "k")
                .replace("qu", "kw")
                .replace("x", "ks");
    }

    /**
     * Edit distance of two skeletons ({@link #skeleton(String)}). Levenshtein: insertion, deletion and
     * substitution of one character each.
     */
    static int distance(String a, String b) {
        if (a.equals(b)) {
            return 0;
        }
        if (a.isEmpty()) {
            return b.length();
        }
        if (b.isEmpty()) {
            return a.length();
        }
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    /** Any primary/alternate pairing is equal; an empty code on both sides is never a match. */
    private static boolean metaphoneEqual(String a, String b) {
        DoubleMetaphone metaphone = METAPHONE.get();
        String primaryA = metaphone.doubleMetaphone(a, false);
        String alternateA = metaphone.doubleMetaphone(a, true);
        String primaryB = metaphone.doubleMetaphone(b, false);
        String alternateB = metaphone.doubleMetaphone(b, true);
        return equalsAny(primaryA, primaryB, alternateB) || equalsAny(alternateA, primaryB, alternateB);
    }

    private static boolean equalsAny(String code, String first, String second) {
        if (code == null || code.isEmpty()) {
            return false;
        }
        return code.equals(first) || code.equals(second);
    }
}
