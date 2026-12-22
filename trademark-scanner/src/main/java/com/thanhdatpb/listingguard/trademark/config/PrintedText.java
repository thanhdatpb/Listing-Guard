package com.thanhdatpb.listingguard.trademark.config;

import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import java.util.Set;

/**
 * The optional {@code printed_text} section of a ruleset (ADR-114): text printed on a product (what the seller typed and what was read from the picture) in
 * which one common English word equals a catalog mark is "Nên xem" instead of "Cần sửa ngay", never lower and never hidden. A phrase of several words, a
 * protected word, a name of {@code famous-marks.v1.txt} and a watched mark keep their level.
 *
 * @param minLetters     the shortest word the word list decides
 * @param shortWords     the shorter words that count as ordinary all the same, in match form
 * @param protectedWords words of the list that are chiefly known as a brand or a character: never lowered
 * @param note           why the finding is lower, for the person who reads it; empty in a ruleset without the section ({@link #NONE})
 */
public record PrintedText(int minLetters, Set<String> shortWords, Set<String> protectedWords, String note) {

    /** The one list a ruleset may name: it is in the scanner's own jar. */
    public static final String WORD_LIST = "common-words-sco-s60-v1";

    public static final PrintedText NONE = new PrintedText(0, Set.of(), Set.of(), "");

    public PrintedText {
        shortWords = Set.copyOf(shortWords);
        protectedWords = Set.copyOf(protectedWords);
    }

    /** @throws TrademarkRulesetException if the ruleset names another list than the one this build holds */
    static PrintedText of(String list, String sha256, int minLetters, Set<String> shortWords, Set<String> protectedWords, String note) {
        if (!WORD_LIST.equals(list)) {
            throw new TrademarkRulesetException("printed_text.word_list must be '" + WORD_LIST + "', got '" + list + "'");
        }
        String held = CommonWordFilter.shipped().scowlSha256();
        if (!held.equals(sha256)) {
            throw new TrademarkRulesetException("printed_text.word_list_sha256 is " + sha256 + " but this build holds " + held);
        }
        return new PrintedText(minLetters, shortWords, protectedWords, note);
    }

    /** Whether the ruleset has the section. */
    public boolean declared() {
        return !note.isEmpty();
    }

    /** Whether a mark of one word, in match form, is an ordinary English word that may be lowered. */
    public boolean isOrdinary(String word) {
        if (protectedWords.contains(word)) {
            return false;
        }
        CommonWordFilter words = CommonWordFilter.shipped();
        // isCommonWord has the famous marks taken out and slang added; the two together are the list without the famous marks
        return shortWords.contains(word) || word.length() >= minLetters && words.isScowlWord(word) && words.isCommonWord(word);
    }
}
