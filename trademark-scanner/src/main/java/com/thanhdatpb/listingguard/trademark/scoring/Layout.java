package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Where the words of one call stand (ADR-144): which texts are prose, so that a general cue counts only near a name there, and where punctuation ends one
 * phrase and begins the next, so that no name is read across it as if it were not there. {@link #NONE} is every ruleset before 2026-12m.
 *
 * @param prose       indexes of the texts that are sentences: the description and the bullet points
 * @param breaks      per text, the tokens before which a phrase ends; bit {@code i} stands between the tokens {@code i - 1} and {@code i}
 * @param cueWords    how many words from a name in prose a general cue may stand; 0: anywhere
 * @param strictForms a misspelled reading of words that are all ordinary is no reading
 */
public record Layout(Set<Integer> prose, List<BitSet> breaks, int cueWords, boolean strictForms) {

    public static final Layout NONE = new Layout(Set.of(), List.of(), 0, false);

    private static final Set<String> PROSE_FIELDS = Set.of("description", "bullet_points");
    /** A comma, semicolon, bar, slash, bullet or line end; a dash with spaces around it. */
    private static final Pattern SEPARATOR = Pattern.compile("[,;|/•·\\r\\n]|\\s[-–—]+\\s");
    /** The same without the line end: on a print it is how the words are stacked, as "DUB" over "NATION", not where a phrase ends. */
    private static final Pattern PRINTED_SEPARATOR = Pattern.compile("[,;|/•·]|\\s[-–—]+\\s");
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?]+\\s");
    /** A full stop after these, or after one letter, does not end a sentence: "St. Louis", "J. K. Rowling". */
    private static final Set<String> ABBREVIATIONS = Set.of("dr", "mr", "mrs", "ms", "st", "mt", "jr", "sr", "vs", "ft", "lt", "sgt", "capt", "col", "gen",
            "prof", "rev", "no", "vol", "co", "inc", "ltd");

    /** @param printed the texts are printed on the product: none of them is a description */
    public static Layout of(List<NormalizedField> fields, boolean printed, int cueWords) {
        Set<Integer> prose = new HashSet<>();
        List<BitSet> breaks = new ArrayList<>(fields.size());
        for (int i = 0; i < fields.size(); i++) {
            NormalizedField field = fields.get(i);
            int bracket = field.name().indexOf('[');
            if (!printed && PROSE_FIELDS.contains(bracket < 0 ? field.name() : field.name().substring(0, bracket))) {
                prose.add(i);
            }
            breaks.add(breaks(field.text(), field.tokens(), printed));
        }
        return new Layout(prose, breaks, cueWords, true);
    }

    /** The places of the tokens of one text where a phrase ends. */
    public static BitSet breaks(String text, List<Token> tokens, boolean printed) {
        BitSet breaks = new BitSet();
        for (int i = 1; i < tokens.size(); i++) {
            Token before = tokens.get(i - 1);
            int from = before.end();
            int to = tokens.get(i).start();
            if (from >= to) {
                continue;
            }
            String gap = text.substring(from, to);
            boolean initial = before.end() - before.start() == 1 || ABBREVIATIONS.contains(before.text());
            if ((printed ? PRINTED_SEPARATOR : SEPARATOR).matcher(gap).find() || !initial && SENTENCE_END.matcher(gap).find()) {
                breaks.set(i);
            }
        }
        return breaks;
    }

    /** Whether punctuation stands between two tokens of {@code start} up to {@code end} of the text. */
    public boolean crosses(int text, int start, int end) {
        if (text >= breaks.size()) {
            return false;
        }
        int next = breaks.get(text).nextSetBit(start + 1);
        return next >= 0 && next < end;
    }

    /** Whether a name is itself written with such punctuation, as "AC/DC" and "Tyler, the Creator" are. */
    public static boolean punctuated(String written) {
        return SEPARATOR.matcher(written).find() || SENTENCE_END.matcher(written).find();
    }

    boolean inProse(int text) {
        return cueWords > 0 && prose.contains(text);
    }

    /** The first token of the words near a name that starts at {@code start}. */
    int from(int start) {
        return Math.max(0, start - cueWords);
    }

    /** The words near the name: itself and up to {@link #cueWords} on either side. */
    List<String> near(List<String> tokens, int start, int end) {
        return tokens.subList(from(start), Math.min(tokens.size(), end + cueWords));
    }
}
