package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.match.Similarity;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Retrieval hypotheses for the experiment. A miss here is never permission to reuse a production audit. */
final class ShadowCandidates {
    static final int MAX_EVENTS = 512;
    private static final int MAX_FUZZY_COMPARISONS = 4096;

    // Only this immutable ruleset has a reviewed catalog-dependent reverse path. New rules can
    // consult a catalog without looking up a span (aliases, phonetics, corpus-wide word counts).
    private static final String REVIEWED_RULESET = "5e2dbfc50b0f08f9a3382fd47ecd53b37c0ef3058231df146e83d4a79b496fe8";

    // TM-QA02, explicit detached shadow only. This is the 11b rule graph and normalization
    // with a four-token exact window and extended HIGH overlap handling.
    private static final String REVIEWED_LONG_EXACT = "9c0c942c64f62949f23bcc4a535b35c41a2b70d4f1ec22741e33baf9e2a3dd3f";

    enum Reason {
        NONE, COMPACT, FUZZY, EVENT_LIMIT_FULL_SCOPE, UNREVIEWED_SCANNER_FULL_SCOPE,
        CUSTOMIZATION, UNREAD_OCR, OCR_RESTORATION, FUZZY_BUDGET;

        boolean fallback() {
            return this != NONE && this != COMPACT && this != FUZZY;
        }
    }

    record Field(String name, String text) {}
    record Selection(Reason reason, String field) {
        boolean selected() { return reason != Reason.NONE; }
    }

    private record Mark(String form, int length) {}

    record Event(String id, String serial, String before, String after) {}

    private final TextNormalizer normalizer;
    private final Set<String> compactMarks = new HashSet<>();
    private final List<Mark> marks;
    private final TrademarkRuleset.Matching matching;
    private final Map<String, Set<String>> byMark = new HashMap<>();
    private final Map<String, String> bySerial = new HashMap<>();
    private final Reason scopeFallback;

    ShadowCandidates(TrademarkRuleset ruleset, boolean scorerEnabled, List<Event> events) {
        this(ruleset, scorerEnabled, events, false);
    }

    ShadowCandidates(TrademarkRuleset ruleset, boolean scorerEnabled, List<Event> events, boolean longExact) {
        this.normalizer = new TextNormalizer(ruleset.normalization());
        this.matching = ruleset.matching();
        boolean reviewed = REVIEWED_RULESET.equals(ruleset.contentHash()) || longExact
                && REVIEWED_LONG_EXACT.equals(ruleset.contentHash()) && "normalization-1".equals(TextNormalizer.VERSION);
        this.scopeFallback = events.size() > MAX_EVENTS ? Reason.EVENT_LIMIT_FULL_SCOPE
                : scorerEnabled || !reviewed
                        ? Reason.UNREVIEWED_SCANNER_FULL_SCOPE : Reason.NONE;
        for (Event event : events.subList(0, Math.min(events.size(), MAX_EVENTS))) {
            bySerial.put(event.serial(), event.id());
            add(event.before(), event.id());
            add(event.after(), event.id());
        }
        marks = byMark.keySet().stream().sorted().map(form -> new Mark(form, length(form))).toList();
    }

    private void add(String text, String event) {
        if (text == null || text.isBlank()) {
            return;
        }
        // V122 forms are already normalized by the same catalog normalizer. Folding again
        // could change a form under custom maps, so keep the stored bytes.
        byMark.computeIfAbsent(text, ignored -> new HashSet<>()).add(event);
        compactMarks.add(text.replace(" ", ""));
    }

    Selection select(List<Field> fields, String designText, AuditStore.Pictures pictures, boolean customization) {
        if (scopeFallback.fallback()) {
            return new Selection(scopeFallback, null);
        }
        if (customization) {
            return new Selection(Reason.CUSTOMIZATION, null);
        }
        if (unread(pictures)) {
            return new Selection(Reason.UNREAD_OCR, "image_ocr");
        }
        // scanPicture appends catalog-dependent restored forms. Even an unchanged restored
        // form can form new n-grams around the appended text, so keep the full path for OCR.
        if (!marks.isEmpty() && pictures.items().stream().anyMatch(image -> !ImageText.plain(image.text()).isBlank())) {
            return new Selection(Reason.OCR_RESTORATION, "image_ocr");
        }
        var texts = new ArrayList<>(fields);
        texts.add(new Field("design_text", designText));
        int remaining = MAX_FUZZY_COMPARISONS;
        for (Field field : texts) {
            if (field.text() == null || field.text().isBlank() || marks.isEmpty()) {
                continue;
            }
            var words = normalizer.tokenTexts(Normalizer.normalize(field.text(), Normalizer.Form.NFC));
            String compact = String.join("", words);
            if (compactMarks.stream().anyMatch(compact::contains)) {
                return new Selection(Reason.COMPACT, field.name());
            }
            var seen = new HashSet<String>();
            for (int start = 0; start < words.size(); start++) {
                var gram = new StringBuilder();
                for (int end = start; end < words.size() && end - start < matching.maxNgramTokens(); end++) {
                    if (end > start) {
                        gram.append(' ');
                    }
                    gram.append(words.get(end));
                    int chars = length(gram);
                    if (chars > matching.fuzzyMaxChars()) {
                        break;
                    }
                    if (chars < matching.fuzzyMinChars() || !seen.add(gram.toString())) {
                        continue;
                    }
                    for (Mark mark : marks) {
                        // No edit sequence can cost less than its length difference. Use the
                        // same quotient as Similarity so a boundary score is never rounded away.
                        int longer = Math.max(chars, mark.length());
                        if ((double) Math.min(chars, mark.length()) / longer < matching.finalThreshold()) {
                            continue;
                        }
                        if (--remaining < 0) {
                            return new Selection(Reason.FUZZY_BUDGET, field.name());
                        }
                        // The forward scanner requires this score AFTER PostgreSQL shortlisting.
                        // Omitting the shortlist here is conservative for padding and Unicode.
                        if (Similarity.score(gram.toString(), mark.form()) >= matching.finalThreshold()) {
                            return new Selection(Reason.FUZZY, field.name());
                        }
                    }
                }
            }
        }
        return new Selection(Reason.NONE, null);
    }

    static boolean unread(AuditStore.Pictures pictures) {
        return pictures.items().stream().anyMatch(picture -> !"DONE".equals(picture.status()) && !"EMPTY".equals(picture.status()));
    }

    private static int length(CharSequence value) {
        return Character.codePointCount(value, 0, value.length());
    }

    Set<String> relatedEvents(NewFinding finding) {
        if (scopeFallback == Reason.EVENT_LIMIT_FULL_SCOPE) {
            return Set.of();
        }
        String serial = finding.serial();
        if (serial != null && bySerial.containsKey(serial)) {
            return Set.of(bySerial.get(serial));
        }
        return finding.mark() == null ? Set.of() : byMark.getOrDefault(normalizer.normalizeMark(finding.mark()), Set.of());
    }

    String scopeFallback() {
        return scopeFallback.fallback() ? scopeFallback.name() : null;
    }
}
