package com.thanhdatpb.listingguard.image.ocr;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The text of one picture as it is kept (ADR-082 §2, ADR-104): the lines of a reading from top to bottom and then from left to right, joined by newlines.
 * A line the engine is not sure of is kept and marked. Text over {@link #MAX_CHARS} is cut and the reading is then {@link Status#INCOMPLETE}. Where each kept line
 * stands on the picture is kept beside it (ADR-123), so that a mark found in the text can be shown there.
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
    /** The most lines one find is shown on: a word repeated all over a design is seen without a mark on each. */
    public static final int MAX_PLACES = 12;
    private static final Pattern WORD = Pattern.compile("\\S+");
    private static final Pattern NO_LETTER = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern ACCENT = Pattern.compile("\\p{M}+");

    public enum Status {
        DONE, EMPTY, INCOMPLETE, FAILED
    }

    /** Where a kept line stands on the picture, in pixels of the picture as a person sees it (a turned photo is upright). */
    public record Box(int left, int top, int right, int bottom) {
    }

    /** A part of a plain text ({@link #plain}); {@code end} is exclusive. */
    public record Part(int start, int end) {
    }

    /**
     * {@code text} is null for a failed reading; {@code engine} is null when the engine did not name itself. {@code boxes} has one box for each kept line, in the
     * order of the text, and is null when nothing was read.
     */
    public record Assembled(Status status, String engine, String text, List<Box> boxes) {

        public Assembled {
            boxes = boxes == null ? null : List.copyOf(boxes);
        }

        public Assembled(Status status, String engine, String text) {
            this(status, engine, text, null);
        }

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
        List<Box> boxes = new ArrayList<>();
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
                    boxes.add(new Box(line.left(), line.top(), line.right(), line.bottom()));
                }
                cut = true;
                break;
            }
            text.append(text.isEmpty() ? "" : "\n").append(kept);
            boxes.add(new Box(line.left(), line.top(), line.right(), line.bottom()));
        }
        Status status = cut ? Status.INCOMPLETE : text.isEmpty() ? Status.EMPTY : Status.DONE;
        return new Assembled(status, engine, text.toString(), boxes);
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

    /** Whether OCR returned text and none of the stored observations was flagged as unsure. */
    public static boolean hasConfidentText(String status, String kept) {
        if (!Status.DONE.name().equals(status)) {
            return false;
        }
        List<Line> observations = lines(kept);
        return !observations.isEmpty() && observations.stream().noneMatch(Line::unsure);
    }

    /** The kept text without the marks: what is checked. */
    public static String plain(String kept) {
        return String.join("\n", lines(kept).stream().map(Line::text).toList());
    }

    /** Where on the picture some of its text is shown: the {@link #touched} lines, at most twelve. */
    public static List<Box> places(String kept, List<Box> boxes, Part at, String words) {
        return touched(kept, boxes, at, words).stream().limit(MAX_PLACES).toList();
    }

    /**
     * Where on the picture some of its text stands (ADR-123): the boxes of the lines that {@code at}, a part of the plain text, touches, and of every other line
     * with the same words. Without a part, as for a check made before places were kept, {@code words} are looked for. From top to bottom; empty when the reading
     * kept no boxes, so that nothing is ever marked at a guess.
     */
    public static List<Box> touched(String kept, List<Box> boxes, Part at, String words) {
        List<Line> lines = lines(kept);
        if (boxes == null || lines.isEmpty() || boxes.size() != lines.size()) {
            return List.of();
        }
        Set<Integer> found = new TreeSet<>();
        String printed = words;
        if (at != null) {
            int from = 0;
            for (int i = 0; i < lines.size(); i++) {
                int to = from + lines.get(i).text().length();
                if (at.start() < to && at.end() > from) {
                    found.add(i);
                }
                from = to + 1;
            }
            String plain = plain(kept);
            if (at.start() >= 0 && at.start() < at.end() && at.end() <= plain.length()) {
                printed = plain.substring(at.start(), at.end());
            }
        }
        found.addAll(holding(lines, printed));
        return found.stream().map(boxes::get).toList();
    }

    /** The lines in which these words stand one after the other, also across the end of a line, or written as one word. */
    private static Set<Integer> holding(List<Line> lines, String words) {
        List<String> wanted = words(words);
        Set<Integer> found = new TreeSet<>();
        if (wanted.isEmpty()) {
            return found;
        }
        List<String> all = new ArrayList<>();
        List<Integer> lineOf = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            for (String word : words(lines.get(i).text())) {
                all.add(word);
                lineOf.add(i);
            }
            if (glued(lines.get(i).text(), words).isPresent()) {
                found.add(i);
            }
        }
        for (int i = 0; i + wanted.size() <= all.size(); i++) {
            if (all.subList(i, i + wanted.size()).equals(wanted)) {
                found.addAll(lineOf.subList(i, i + wanted.size()));
            }
        }
        return found;
    }

    private static List<String> words(String text) {
        if (text == null) {
            return List.of();
        }
        String folded = ACCENT.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
        return NO_LETTER.splitAsStream(folded).filter(word -> !word.isEmpty()).toList();
    }

    /**
     * Where in a plain text a mark stands that is written there without its spaces ("JUSTDOIT") or with more of them ("J U S T"): the word or the whole line, as
     * {@link #joinedForms} takes them. The first one; empty when there is none.
     */
    public static Optional<Part> glued(String plain, String mark) {
        String wanted = join(mark);
        if (wanted.isEmpty()) {
            return Optional.empty();
        }
        int from = 0;
        for (String line : plain.split("\n", -1)) {
            Matcher word = WORD.matcher(line);
            while (word.find()) {
                if (join(word.group()).equals(wanted)) {
                    return Optional.of(new Part(from + word.start(), from + word.end()));
                }
            }
            if (join(line).equals(wanted)) {
                return Optional.of(new Part(from, from + line.length()));
            }
            from += line.length() + 1;
        }
        return Optional.empty();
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
