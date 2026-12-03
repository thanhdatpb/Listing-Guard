package com.thanhdatpb.listingguard.api.app.workbench;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The places of the text to mark in the inputs of the Workbench (ADR-081 §2.7). The browser draws what the server says and finds no word itself (ADR-080 rule 3), so
 * this turns the position of each finding, which is in the text of its field as the audit read it ({@code FieldTexts}), into a position in the text of the input as the
 * browser holds it, in UTF-16 units like a JavaScript string, and keeps a mark only when it can be shown to be right: the text of the input at that place must be
 * exactly the text the finding matched. A finding that cannot be placed is simply not here; it is still in the panel and in the line under the input.
 *
 * <p>Where the text of a field sits in its input depends on the field. A column that is one field: the whole text of the field is in the input, at the place
 * {@link String#indexOf} finds it (it starts after the spaces the audit's {@code trim} took off). A list in one input (Etsy's tags, comma-separated): the n-th entry of
 * the list is the n-th non-blank piece between the commas. Line breaks are those of {@code textarea.value} (a line feed): {@link #lineBreaks} turns what a browser posted
 * (a carriage return and a line feed) into them, as {@code ListingEditor} does before it builds the listing, so a position counts the same on both sides. INFO findings
 * are never marked. Where marks overlap the worse finding keeps the place, and a new risk wins over a known one.
 */
public final class WorkbenchMarks {

    private WorkbenchMarks() {
    }

    /** A place in the input: from {@code start} to {@code end} (exclusive), {@code tone} {@code high} (error, high risk) or {@code warn} (warning, medium risk). */
    public record Mark(int start, int end, String tone) {
    }

    /** The input a field is typed in: its id, the text it holds now (line breaks as {@link #lineBreaks}) and whether it holds a list of entries. */
    public record Input(String id, String value, boolean whole) {
    }

    /** The text of a textarea as a script reads it: every line break is a line feed. */
    public static String lineBreaks(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /**
     * @param findings the findings of the check, in the order of the check
     * @param texts    the text of each field by its path, as the check read it ({@code title}, {@code bullet_points[0]}, {@code tags[2]}...)
     * @param inputOf  the input a path is typed in, or null when none is
     * @return the marks by input id, each list in order of place and without overlap
     */
    public static Map<String, List<Mark>> compute(List<StoredFinding> findings, Map<String, String> texts, Function<String, Input> inputOf) {
        record Candidate(int start, int end, int weight, boolean fresh) {
        }
        Map<String, List<Candidate>> byInput = new LinkedHashMap<>();
        Map<String, Integer> bases = new HashMap<>();
        for (StoredFinding finding : findings) {
            if (finding.level() == Level.INFO || finding.field() == null || !finding.hasSpan()) {
                continue;
            }
            String text = texts.get(finding.field());
            Input input = text == null ? null : inputOf.apply(finding.field());
            if (input == null || input.id() == null || finding.spanStart() < 0 || finding.spanEnd() > text.length() || finding.spanStart() >= finding.spanEnd()) {
                continue;
            }
            int base = bases.computeIfAbsent(finding.field(), path -> base(path, text, input));
            if (base < 0) {
                continue;
            }
            int start = base + finding.spanStart();
            int end = base + finding.spanEnd();
            if (end > input.value().length() || !onBoundaries(input.value(), start, end) || !onBoundaries(text, finding.spanStart(), finding.spanEnd())
                    || !input.value().regionMatches(start, text, finding.spanStart(), finding.spanEnd() - finding.spanStart())) {
                continue;
            }
            byInput.computeIfAbsent(input.id(), id -> new ArrayList<>()).add(new Candidate(start, end, finding.level().weight(), finding.isNew()));
        }
        Map<String, List<Mark>> marks = new LinkedHashMap<>();
        byInput.forEach((id, candidates) -> {
            // the worst first, a new risk before a known one, then the one that starts first: a worse finding wins an overlap
            candidates.sort(Comparator.<Candidate>comparingInt(c -> -c.weight()).thenComparing(c -> !c.fresh()).thenComparingInt(Candidate::start));
            List<Mark> placed = new ArrayList<>();
            for (Candidate candidate : candidates) {
                boolean free = placed.stream().noneMatch(mark -> candidate.start() < mark.end() && mark.start() < candidate.end());
                if (free) {
                    placed.add(new Mark(candidate.start(), candidate.end(), candidate.weight() >= 3 ? "high" : "warn"));
                }
            }
            placed.sort(Comparator.comparingInt(Mark::start));
            marks.put(id, List.copyOf(placed));
        });
        return marks;
    }

    /** Where the text of the field begins in the input, or -1 when it cannot be shown. */
    private static int base(String path, String text, Input input) {
        if (!input.whole()) {
            return input.value().indexOf(text);
        }
        int open = path.lastIndexOf('[');
        if (open < 0 || !path.endsWith("]")) {
            return -1;
        }
        int wanted;
        try {
            wanted = Integer.parseInt(path.substring(open + 1, path.length() - 1));
        } catch (NumberFormatException e) {
            return -1;
        }
        // the entries of a list in one input are the pieces between commas (or between lines) that are not blank, counted as the audit counts them
        for (char separator : new char[] {',', '\n'}) {
            int found = entry(input.value(), separator, wanted, text);
            if (found >= 0) {
                return found;
            }
        }
        return -1;
    }

    private static int entry(String value, char separator, int wanted, String text) {
        int index = 0;
        int from = 0;
        while (from <= value.length()) {
            int next = value.indexOf(separator, from);
            int stop = next < 0 ? value.length() : next;
            String piece = value.substring(from, stop);
            if (!piece.isBlank()) {
                if (index == wanted) {
                    int lead = piece.length() - piece.stripLeading().length();
                    String bare = piece.strip();
                    if (bare.equals(text)) {
                        return from + lead;
                    }
                    return piece.equals(text) ? from : -1;
                }
                index++;
            }
            if (next < 0) {
                break;
            }
            from = next + 1;
        }
        return -1;
    }

    /**
     * The text of an input that holds a list (Etsy's tags, comma-separated) with its {@code index}-th entry replaced by {@code replacement}, or dropped when that is
     * null; null when that entry is not {@code expected} (the suggestion was not made for this text). The other entries keep their words and are joined with ", ".
     */
    public static String withEntry(String value, int index, String expected, String replacement) {
        if (index < 0 || value == null) {
            return null;
        }
        List<String> entries = new ArrayList<>();
        for (String piece : value.split(",", -1)) {
            if (!piece.isBlank()) {
                entries.add(piece.strip());
            }
        }
        if (index >= entries.size() || !entries.get(index).equals(expected)) {
            return null;
        }
        if (replacement == null) {
            entries.remove(index);
        } else {
            entries.set(index, replacement.strip());
        }
        return String.join(", ", entries);
    }

    /** A place never starts or ends between the two halves of a surrogate pair: that is half a character. */
    private static boolean onBoundaries(String text, int start, int end) {
        if (start < 0 || end > text.length() || start >= end) {
            return false;
        }
        return !(start > 0 && Character.isLowSurrogate(text.charAt(start)) && Character.isHighSurrogate(text.charAt(start - 1)))
                && !(end < text.length() && Character.isLowSurrogate(text.charAt(end)) && Character.isHighSurrogate(text.charAt(end - 1)));
    }
}
