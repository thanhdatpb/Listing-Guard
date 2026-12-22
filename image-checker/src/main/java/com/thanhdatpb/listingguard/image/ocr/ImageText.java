package com.thanhdatpb.listingguard.image.ocr;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The text of one picture as it is kept (ADR-082 §2, ADR-104): the lines of a reading from top to bottom and then from left to right, joined by newlines.
 * A line the engine is not sure of is kept and marked. Text over {@link #MAX_CHARS} is cut and the reading is then {@link Status#INCOMPLETE}.
 */
public final class ImageText {

    /** The longest text that is kept. */
    public static final int MAX_CHARS = 10_000;
    /** A line the engine is less sure of than this is marked. */
    public static final double LOW_CONFIDENCE = 0.6;
    /** What stands before a marked line in the kept text; {@link #lines} takes it off again. */
    static final String UNSURE = "⁇ ";

    /** A glued word shorter than this is not split into words, and one longer than this is not split either. */
    private static final int SPLIT_MIN = 5;
    private static final int SPLIT_MAX = 24;
    private static final int SPLIT_PARTS = 4;
    /** The most forms made from one text, so that a picture full of text cannot grow without bound. */
    private static final int MAX_FORMS = 40_000;

    public enum Status {
        DONE, EMPTY, INCOMPLETE, FAILED
    }

    /** {@code text} is null for a failed reading; {@code engine} is null when the engine did not name itself. */
    public record Assembled(Status status, String engine, String text) {
        @Override
        public String toString() {
            return "Assembled[status=" + status + "]";
        }
    }

    /** One kept line. */
    public record Line(String text, boolean unsure) {
        @Override
        public String toString() {
            return "Line[unsure=" + unsure + "]";
        }
    }

    private ImageText() {
    }

    /** The kept form of a reading that the engine made: DONE or EMPTY, FAILED for a picture it refused. */
    public static Assembled assemble(OcrReading reading) {
        return assemble(reading, false);
    }

    /** @param columns two columns of lines are kept one after the other instead of line by line across both (ADR-114) */
    public static Assembled assemble(OcrReading reading, boolean columns) {
        String engine = reading.model() == null || reading.model().isBlank() ? null : reading.model();
        if (reading.status() != OcrReading.Status.DONE && reading.status() != OcrReading.Status.EMPTY) {
            return new Assembled(Status.FAILED, engine, null);
        }
        StringBuilder text = new StringBuilder();
        boolean cut = reading.truncated();
        List<OcrReading.Line> rows = ordered(reading.lines());
        for (OcrReading.Line line : columns ? byColumn(rows) : rows) {
            String words = line.text() == null ? "" : line.text().replaceAll("[\\r\\n]+", " ").strip();
            if (words.isEmpty()) {
                continue;
            }
            String kept = (line.confidence() < LOW_CONFIDENCE ? UNSURE : "") + words;
            int room = MAX_CHARS - text.length() - (text.isEmpty() ? 0 : 1);
            if (kept.length() > room) {
                if (room > UNSURE.length()) {
                    int end = Character.isHighSurrogate(kept.charAt(room - 1)) ? room - 1 : room;
                    text.append(text.isEmpty() ? "" : "\n").append(kept, 0, end);
                }
                cut = true;
                break;
            }
            text.append(text.isEmpty() ? "" : "\n").append(kept);
        }
        Status status = cut ? Status.INCOMPLETE : text.isEmpty() ? Status.EMPTY : Status.DONE;
        return new Assembled(status, engine, text.toString());
    }

    /**
     * Top to bottom, then left to right. Lines whose middles are within half a line's height of the first line of a row are one row, so that two
     * words side by side, one a little higher, are still read from the left.
     */
    private static List<OcrReading.Line> ordered(List<OcrReading.Line> lines) {
        List<OcrReading.Line> byTop = new ArrayList<>(lines);
        byTop.sort(Comparator.comparingDouble(ImageText::middle).thenComparingInt(OcrReading.Line::left));
        List<OcrReading.Line> ordered = new ArrayList<>(byTop.size());
        List<OcrReading.Line> row = new ArrayList<>();
        for (OcrReading.Line line : byTop) {
            if (!row.isEmpty()) {
                OcrReading.Line first = row.get(0);
                if (middle(line) - middle(first) > Math.max(1, first.bottom() - first.top()) / 2.0) {
                    flush(row, ordered);
                }
            }
            row.add(line);
        }
        flush(row, ordered);
        return ordered;
    }

    /**
     * The same lines with two columns read one after the other, so that words printed under each other stay together. Two columns are two groups of at least
     * two lines each that stand beside each other, with a gap of at least the height of a line between them (words of one line stand closer) and no line that
     * reaches across both between them; a line across both above or below them keeps its place. Anything else is left in rows.
     */
    private static List<OcrReading.Line> byColumn(List<OcrReading.Line> rows) {
        if (rows.size() < 4) {
            return rows;
        }
        List<Integer> heights = rows.stream().map(line -> line.bottom() - line.top()).sorted().toList();
        int gap = Math.max(1, heights.get(heights.size() / 2));
        List<OcrReading.Line> best = rows;
        int lines = 0;
        for (int x : rows.stream().map(OcrReading.Line::left).distinct().toList()) {
            List<OcrReading.Line> left = rows.stream().filter(line -> line.right() <= x - gap).toList();
            List<OcrReading.Line> right = rows.stream().filter(line -> line.left() >= x).toList();
            int smaller = Math.min(left.size(), right.size());
            if (smaller < 2 || smaller <= lines) {
                continue;
            }
            int top = Math.max(top(left), top(right));
            int bottom = Math.min(bottom(left), bottom(right));
            int shorter = Math.min(bottom(left) - top(left), bottom(right) - top(right));
            List<OcrReading.Line> across = rows.stream().filter(line -> !left.contains(line) && !right.contains(line)).toList();
            if (2 * (bottom - top) < shorter || across.stream().anyMatch(line -> middle(line) > top && middle(line) < bottom)) {
                continue;
            }
            List<OcrReading.Line> read = new ArrayList<>(across.stream().filter(line -> middle(line) <= top).toList());
            read.addAll(left);
            read.addAll(right);
            read.addAll(across.stream().filter(line -> middle(line) > top).toList());
            best = read;
            lines = smaller;
        }
        return best;
    }

    private static int top(List<OcrReading.Line> lines) {
        return lines.stream().mapToInt(OcrReading.Line::top).min().orElse(0);
    }

    private static int bottom(List<OcrReading.Line> lines) {
        return lines.stream().mapToInt(OcrReading.Line::bottom).max().orElse(0);
    }

    private static void flush(List<OcrReading.Line> row, List<OcrReading.Line> ordered) {
        row.sort(Comparator.comparingInt(OcrReading.Line::left));
        ordered.addAll(row);
        row.clear();
    }

    private static double middle(OcrReading.Line line) {
        return (line.top() + line.bottom()) / 2.0;
    }

    /** The lines of a kept text, with the mark of an unsure line taken off and said. */
    public static List<Line> lines(String kept) {
        if (kept == null || kept.isEmpty()) {
            return List.of();
        }
        return kept.lines().map(line -> line.startsWith(UNSURE) ? new Line(line.substring(UNSURE.length()), true) : new Line(line, false))
                .filter(line -> !line.text().isBlank()).toList();
    }

    /** The kept text without the marks: what is checked. */
    public static String plain(String kept) {
        return String.join("\n", lines(kept).stream().map(Line::text).toList());
    }

    /**
     * The words and lines of a text with their spaces removed, in lower case: each word and each whole line. A stylised font often loses its spaces
     * ("JUSTDOIT") or gains some ("J U S T"), and these are what a mark is compared with once its own spaces are removed.
     */
    public static Set<String> joinedForms(String plain) {
        Set<String> forms = new LinkedHashSet<>();
        plain.lines().forEach(line -> {
            for (String word : line.strip().split("\\s+")) {
                add(forms, word);
            }
            add(forms, line);
        });
        return forms;
    }

    private static void add(Set<String> forms, String word) {
        String joined = join(word);
        if (joined.length() >= SPLIT_MIN && joined.length() <= SPLIT_MAX && forms.size() < MAX_FORMS) {
            forms.add(joined);
        }
    }

    /** Letters and digits only, in lower case: a mark and a word of a picture are the same here when only spaces and punctuation differ. */
    public static String join(String text) {
        StringBuilder joined = new StringBuilder(text.length());
        text.codePoints().filter(Character::isLetterOrDigit).forEach(c -> joined.appendCodePoint(Character.toLowerCase(c)));
        return joined.toString();
    }

    /** Every way to write the joined forms as at most four words: {@code justdoit} gives {@code just do it} among others. */
    public static Set<String> splits(Set<String> joinedForms) {
        Set<String> splits = new LinkedHashSet<>();
        for (String form : joinedForms) {
            split(form, 0, new StringBuilder(), 1, splits);
        }
        return splits;
    }

    private static void split(String form, int from, StringBuilder before, int part, Set<String> into) {
        if (into.size() >= MAX_FORMS) {
            return;
        }
        into.add(before + form.substring(from));
        if (part == SPLIT_PARTS) {
            return;
        }
        int length = before.length();
        for (int to = from + 1; to < form.length(); to++) {
            before.append(form, from, to).append(' ');
            split(form, to, before, part + 1, into);
            before.setLength(length);
        }
    }
}
