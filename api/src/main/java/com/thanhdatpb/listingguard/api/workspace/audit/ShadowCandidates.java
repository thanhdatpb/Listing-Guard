package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Retrieval hypotheses for the experiment. A miss here is never permission to reuse a production audit. */
final class ShadowCandidates {
    static final int MAX_EVENTS = 512;

    record Event(String id, String serial, String before, String after) {}

    private final TextNormalizer normalizer;
    private final Set<String> tokens = new HashSet<>();
    private final Set<String> compactMarks = new HashSet<>();
    private final Set<String> grams = new HashSet<>();
    private final Map<String, Set<String>> byMark = new HashMap<>();
    private final Map<String, String> bySerial = new HashMap<>();
    private final boolean widen;

    ShadowCandidates(TextNormalizer normalizer, List<Event> events) {
        this.normalizer = normalizer;
        this.widen = events.size() > MAX_EVENTS;
        for (Event event : events.subList(0, Math.min(events.size(), MAX_EVENTS))) {
            bySerial.put(event.serial(), event.id());
            add(event.before(), event.id());
            add(event.after(), event.id());
        }
    }

    private void add(String text, String event) {
        if (text == null || text.isBlank()) {
            return;
        }
        var words = normalizer.tokenTexts(text);
        if (words.isEmpty()) {
            return;
        }
        byMark.computeIfAbsent(String.join(" ", words), ignored -> new HashSet<>()).add(event);
        tokens.addAll(words);
        String compact = String.join("", words);
        compactMarks.add(compact);
        trigrams(compact, grams);
    }

    boolean selects(List<String> fields, String designText, AuditStore.Pictures pictures) {
        if (widen || unread(pictures)) {
            return true;
        }
        var texts = new ArrayList<>(fields);
        if (designText != null) {
            texts.add(designText);
        }
        pictures.items().forEach(image -> texts.add(ImageText.plain(image.text())));
        return texts.stream().anyMatch(this::matches);
    }

    static boolean unread(AuditStore.Pictures pictures) {
        return pictures.items().stream().anyMatch(picture -> !"DONE".equals(picture.status()) && !"EMPTY".equals(picture.status()));
    }

    private boolean matches(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        var words = normalizer.tokenTexts(text);
        if (words.stream().anyMatch(tokens::contains)) {
            return true;
        }
        String compact = String.join("", words);
        if (compactMarks.stream().anyMatch(compact::contains)) {
            return true;
        }
        for (int i = 0; i + 3 <= compact.length(); i++) {
            if (grams.contains(compact.substring(i, i + 3))) {
                return true;
            }
        }
        return false;
    }

    private static void trigrams(String compact, Set<String> target) {
        for (int i = 0; i + 3 <= compact.length(); i++) {
            target.add(compact.substring(i, i + 3));
        }
    }

    Set<String> relatedEvents(NewFinding finding) {
        if (widen) {
            return Set.of();
        }
        String serial = finding.serial();
        if (serial != null && bySerial.containsKey(serial)) {
            return Set.of(bySerial.get(serial));
        }
        return finding.mark() == null ? Set.of() : byMark.getOrDefault(normalizer.normalizeMark(finding.mark()), Set.of());
    }

    boolean widened() {
        return widen;
    }
}
