package com.thanhdatpb.listingguard.trademark.match;

import java.util.Locale;

import com.thanhdatpb.listingguard.trademark.normalize.EnhancedNormalizer;

import org.apache.commons.codec.language.DoubleMetaphone;

/**
 * The sound-alike signal: a listing token that sounds like a mark token but is not another real word
 * (phonetic-matching.v1.md, ADR-095 Step 4).
 *
 * <p>All four conditions must hold:
 * <ol>
 *   <li>Double Metaphone equal (primary or alternate on either side), max code length 8. The blended
 *       score of the design note is not used: it fails its own examples.</li>
 *   <li>Edit distance on the Step 2 EnhancedNormalizer skeleton (TR39 plus its leet map) at most
 *       {@code max(2, len(mark token) / 3)}.</li>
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
    private static final ThreadLocal<int[][]> DISTANCE_ROWS = ThreadLocal.withInitial(
            () -> new int[][]{new int[32], new int[32]});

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

    /**
     * Verifies a candidate after the caller has already established Double Metaphone equality.
     * The supplied skeletons are the Step 2 skeletons for the two tokens. This keeps the direct
     * verification path lossless without recomputing the same metaphone and skeleton values for
     * every posting in an oversized phonetic row.
     */
    public boolean isSoundAlikeWithKnownMetaphone(String listingToken, String markToken,
                                                   String listingSkeleton, String markSkeleton) {
        return isSoundAlikeWithKnownMetaphone(listingToken, markToken, listingSkeleton, markSkeleton,
                commonWords.isCommonWord(listingToken));
    }

    /** Same verification with the common-word result supplied by the caller. */
    public boolean isSoundAlikeWithKnownMetaphone(String listingToken, String markToken,
                                                   String listingSkeleton, String markSkeleton,
                                                   boolean listingIsCommon) {
        return isSoundAlikeWithKnownMetaphone(listingToken, markToken, listingSkeleton, markSkeleton,
                listingIsCommon, bigramMask(listingSkeleton), bigramMask(markSkeleton));
    }

    /** Same verification with cached bigram masks for high-fan-out rows. */
    public boolean isSoundAlikeWithKnownMetaphone(String listingToken, String markToken,
                                                   String listingSkeleton, String markSkeleton,
                                                   boolean listingIsCommon, long listingBigramMask,
                                                   long markBigramMask) {
        if (listingToken == null || markToken == null || listingSkeleton == null || markSkeleton == null) {
            return false;
        }
        if (markToken.length() < MIN_MARK_LENGTH || listingIsCommon) {
            return false;
        }
        int budget = Math.max(2, markToken.length() / 3);
        int requiredBigrams = Math.min(listingSkeleton.length(), markSkeleton.length()) - 1 - 2 * budget;
        if (requiredBigrams > 0 && (listingBigramMask & markBigramMask) == 0L) {
            return false;
        }
        return withinDistance(listingSkeleton, markSkeleton, budget);
    }

    /** Whether this matcher's common-word filter rejects a listing token. */
    public boolean isCommonWord(String token) {
        return commonWords.isCommonWord(token);
    }

    /** A collision-tolerant bit mask used only as a safe no-common-bigram rejection filter. */
    public static long bigramMask(String text) {
        long mask = 0L;
        for (int i = 0; i + 1 < text.length(); i++) {
            int hash = text.charAt(i) * 31 + text.charAt(i + 1);
            int bit = (hash * 0x9e3779b9) >>> 26;
            mask |= 1L << bit;
        }
        return mask;
    }

    /** The Step 2 TR39 + leet skeleton shared by all fuzzy matching signals. */
    static String skeleton(String token) {
        return EnhancedNormalizer.skeleton(token);
    }

    /**
     * Edit distance of two skeletons ({@link #skeleton(String)}). Levenshtein: insertion, deletion and
     * substitution of one character each.
     */
    public static int distance(String a, String b) {
        if (a.equals(b)) {
            return 0;
        }
        if (a.isEmpty()) {
            return b.length();
        }
        if (b.isEmpty()) {
            return a.length();
        }
        if (b.length() > a.length()) {
            String swap = a;
            a = b;
            b = swap;
        }
        int width = b.length() + 1;
        int[][] rows = DISTANCE_ROWS.get();
        if (rows[0].length < width) {
            int capacity = Math.max(width, rows[0].length * 2);
            rows = new int[][]{new int[capacity], new int[capacity]};
            DISTANCE_ROWS.set(rows);
        }
        int[] previous = rows[0];
        int[] current = rows[1];
        for (int j = 0; j < width; j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j < width; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    /** Allocation-free bounded Levenshtein for the high-fan-out direct verification path. */
    private static boolean withinDistance(String a, String b, int limit) {
        if (a.equals(b)) {
            return true;
        }
        if (Math.abs(a.length() - b.length()) > limit) {
            return false;
        }
        if (!passesBigramFilter(a, b, limit)) {
            return false;
        }
        if (b.length() > a.length()) {
            String swap = a;
            a = b;
            b = swap;
        }
        int width = b.length() + 1;
        int[][] rows = DISTANCE_ROWS.get();
        if (rows[0].length < width) {
            int capacity = Math.max(width, rows[0].length * 2);
            rows = new int[][]{new int[capacity], new int[capacity]};
            DISTANCE_ROWS.set(rows);
        }
        int[] previous = rows[0];
        int[] current = rows[1];
        for (int j = 0; j < width; j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            int rowMinimum = current[0];
            char aChar = a.charAt(i - 1);
            for (int j = 1; j < width; j++) {
                int cost = aChar == b.charAt(j - 1) ? 0 : 1;
                int value = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1),
                        previous[j - 1] + cost);
                current[j] = value;
                rowMinimum = Math.min(rowMinimum, value);
            }
            if (rowMinimum > limit) {
                return false;
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()] <= limit;
    }

    /** Safe q-gram lower bound: one edit changes at most two adjacent bigrams. */
    private static boolean passesBigramFilter(String a, String b, int limit) {
        int aGrams = Math.max(0, a.length() - 1);
        int bGrams = Math.max(0, b.length() - 1);
        int required = Math.max(0, Math.min(aGrams, bGrams) - 2 * limit);
        if (required == 0 || bGrams > Long.SIZE) {
            return true;
        }
        long used = 0L;
        int common = 0;
        for (int i = 0; i < aGrams; i++) {
            char first = a.charAt(i);
            char second = a.charAt(i + 1);
            for (int j = 0; j < bGrams; j++) {
                long bit = 1L << j;
                if ((used & bit) == 0L && first == b.charAt(j) && second == b.charAt(j + 1)) {
                    used |= bit;
                    if (++common >= required) {
                        return true;
                    }
                    break;
                }
            }
        }
        return common >= required;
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
