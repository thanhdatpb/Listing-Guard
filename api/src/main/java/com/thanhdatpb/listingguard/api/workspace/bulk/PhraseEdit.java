package com.thanhdatpb.listingguard.api.workspace.bulk;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces or removes a phrase in one text (ADR-073 §6), as a pure function. With whole words a match may not be next to a letter, a mark, a digit or an
 * underscore; ignoring case follows Unicode. Removing a phrase also removes what it would leave behind next to it: a doubled space, a space before a mark of
 * punctuation, an empty pair of brackets, and a separator left at the start or the end of a line. Nothing else of the text is touched.
 */
public final class PhraseEdit {

    private static final String SEPARATORS = " \t ,;|-–—:/&";
    private static final String PUNCTUATION = ",.;:!?)";

    private PhraseEdit() {
    }

    /** @param replacement what takes the place of each match; empty removes the phrase */
    public record Options(String find, String replacement, boolean wholeWord, boolean ignoreCase) {
    }

    public record Result(String text, int matches) {
    }

    public static Result apply(String text, Options options) {
        if (text == null || text.isEmpty() || options.find() == null || options.find().isBlank()) {
            return new Result(text, 0);
        }
        Pattern pattern = pattern(options);
        Result result = edit(text, pattern, options.replacement() == null ? "" : options.replacement());
        if (result.matches() > 0) {
            return result;
        }
        // a text typed with combining marks (NFD) still matches the phrase typed with composed letters
        String composed = Normalizer.normalize(text, Normalizer.Form.NFC);
        return composed.equals(text) ? result : edit(composed, pattern, options.replacement() == null ? "" : options.replacement()).matches() > 0
                ? edit(composed, pattern, options.replacement() == null ? "" : options.replacement()) : result;
    }

    static Pattern pattern(Options options) {
        String quoted = Pattern.quote(Normalizer.normalize(options.find().strip(), Normalizer.Form.NFC));
        String regex = options.wholeWord() ? "(?<![\\p{L}\\p{M}\\p{N}_])" + quoted + "(?![\\p{L}\\p{M}\\p{N}_])" : quoted;
        return Pattern.compile(regex, options.ignoreCase() ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0);
    }

    private static Result edit(String text, Pattern pattern, String replacement) {
        Matcher matcher = pattern.matcher(text);
        List<int[]> spans = new ArrayList<>();
        while (matcher.find()) {
            spans.add(new int[] {matcher.start(), matcher.end()});
        }
        if (spans.isEmpty()) {
            return new Result(text, 0);
        }
        String out = text;
        // from the last match to the first, so the positions before it stay right
        for (int i = spans.size() - 1; i >= 0; i--) {
            String before = out.substring(0, spans.get(i)[0]);
            String after = out.substring(spans.get(i)[1]);
            out = replacement.isEmpty() ? remove(before, after) : before + replacement + after;
        }
        return new Result(out, spans.size());
    }

    /** The two sides of a removed phrase, joined without what the removal would leave between them. */
    private static String remove(String before, String after) {
        String left = before;
        String right = after;
        if (left.isEmpty() || left.endsWith("\n")) {
            right = stripStart(right, SEPARATORS);
        }
        if (right.isEmpty() || right.startsWith("\n") || right.startsWith("\r")) {
            left = stripEnd(left, SEPARATORS);
        }
        if (!left.isEmpty() && isSpace(left.charAt(left.length() - 1)) && !right.isEmpty() && isSpace(right.charAt(0))) {
            right = stripStart(right, " \t ");
        }
        if (!right.isEmpty() && PUNCTUATION.indexOf(right.charAt(0)) >= 0) {
            left = stripEnd(left, " \t ");
        }
        if (left.endsWith("(") && right.startsWith(")")) {
            left = stripEnd(left.substring(0, left.length() - 1), " \t ");
            right = right.substring(1);
        }
        return left + right;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == ' ';
    }

    private static String stripStart(String text, String chars) {
        int i = 0;
        while (i < text.length() && chars.indexOf(text.charAt(i)) >= 0) {
            i++;
        }
        return text.substring(i);
    }

    private static String stripEnd(String text, String chars) {
        int i = text.length();
        while (i > 0 && chars.indexOf(text.charAt(i - 1)) >= 0) {
            i--;
        }
        return text.substring(0, i);
    }
}
