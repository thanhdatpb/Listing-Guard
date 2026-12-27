package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;

/**
 * One list of names with the words that say whose a name is (ADR-135): college sports, organisations and well-known people. An entry has the text, the group of a
 * finding when no cue stands (none: nothing is reported), the group beside one of its cues, and the group beside one of its weaker cues. A cue may stand anywhere in
 * the listing or design outside the name itself. A list is one JSON document with {@code cue_sets} and {@code entries}, or, gzipped, one line with the cue sets and
 * one line an entry. A cue written {@code @set} is every cue of that set.
 */
final class NamedEntries {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** One way to write an entry, as match tokens. */
    private record Entry(List<String> tokens, String name, String detail, FamousNames.Group alone, Set<List<String>> cues, FamousNames.Group cueGroup,
                         Set<List<String>> weakCues, FamousNames.Group weakCueGroup, Set<String> notBefore) {
    }

    /** A name found in one text. */
    record Found(FamousNames.Group group, int start, int endExclusive, String name, String detail) {
    }

    /** The first token of a text to the entries that begin with it. */
    void indexNames(NameVariants index) {
        byFirst.values().forEach(entries -> entries.forEach(entry -> index.add(String.join(" ", entry.tokens()))));
    }

    private final Map<String, List<Entry>> byFirst = new HashMap<>();
    private final Set<List<String>> everyCue = new LinkedHashSet<>();
    private final Set<String> ownWords = new LinkedHashSet<>();

    private NamedEntries() {
    }

    static NamedEntries load(String resource, TextNormalizer normalizer) {
        NamedEntries list = new NamedEntries();
        try (InputStream in = NamedEntries.class.getResourceAsStream("/matching/" + resource)) {
            if (in == null) {
                throw new TrademarkRulesetException("The list of well-known names '" + resource + "' is not in this build");
            }
            if (resource.endsWith(".gz")) {
                BufferedReader lines = new BufferedReader(new InputStreamReader(new GZIPInputStream(in), StandardCharsets.UTF_8));
                JsonNode head = JSON.readTree(lines.readLine());
                Map<String, Set<List<String>>> sets = cueSets(head, normalizer);
                Map<List<String>, Set<List<String>>> shared = new HashMap<>();
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    list.add(JSON.readTree(line), sets, shared, normalizer);
                }
            } else {
                JsonNode document = JSON.readTree(in.readAllBytes());
                Map<String, Set<List<String>>> sets = cueSets(document, normalizer);
                Map<List<String>, Set<List<String>>> shared = new HashMap<>();
                document.path("entries").forEach(entry -> list.add(entry, sets, shared, normalizer));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + resource, e);
        }
        if (list.byFirst.isEmpty()) {
            throw new TrademarkRulesetException("The list of well-known names '" + resource + "' has no entry");
        }
        return list;
    }

    private static Map<String, Set<List<String>>> cueSets(JsonNode document, TextNormalizer normalizer) {
        Map<String, Set<List<String>>> sets = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> set : document.path("cue_sets").properties()) {
            Set<List<String>> cues = new LinkedHashSet<>();
            set.getValue().forEach(cue -> cues.add(normalizer.tokenTexts(cue.asText())));
            cues.remove(List.<String>of());
            sets.put(set.getKey(), Set.copyOf(cues));
        }
        return sets;
    }

    /** Entries with the same cues hold one set of them: thousands of people share three. */
    private static Set<List<String>> cues(JsonNode written, Map<String, Set<List<String>>> sets, Map<List<String>, Set<List<String>>> shared,
                                          TextNormalizer normalizer) {
        List<String> key = new ArrayList<>();
        written.forEach(cue -> key.add(cue.asText()));
        Set<List<String>> known = shared.get(key);
        if (known != null) {
            return known;
        }
        Set<List<String>> cues = new LinkedHashSet<>();
        for (String text : key) {
            if (text.startsWith("@")) {
                Set<List<String>> set = sets.get(text.substring(1));
                if (set == null) {
                    throw new TrademarkRulesetException("A list of well-known names names the unknown set of cues '" + text + "'");
                }
                cues.addAll(set);
            } else {
                cues.addAll(spellings(text, normalizer));
            }
        }
        cues.remove(List.<String>of());
        Set<List<String>> copy = Set.copyOf(cues);
        shared.put(key, copy);
        return copy;
    }

    private static FamousNames.Group group(JsonNode entry, String key) {
        String name = entry.path(key).asText("");
        return name.isEmpty() ? null : FamousNames.Group.valueOf(name.toUpperCase(Locale.ROOT));
    }

    /** "O-H I-O" as written and without its hyphens: a text writes it either way. */
    private static Set<List<String>> spellings(String text, TextNormalizer normalizer) {
        Set<List<String>> spellings = new LinkedHashSet<>();
        spellings.add(List.copyOf(normalizer.tokenTexts(text)));
        spellings.add(List.copyOf(normalizer.tokenTexts(text.replace("-", ""))));
        spellings.remove(List.<String>of());
        return spellings;
    }

    private void add(JsonNode entry, Map<String, Set<List<String>>> sets, Map<List<String>, Set<List<String>>> shared, TextNormalizer normalizer) {
        String text = entry.path("text").asText("");
        FamousNames.Group alone = group(entry, "alone");
        FamousNames.Group cueGroup = group(entry, "cue_group");
        FamousNames.Group weakCueGroup = group(entry, "weak_cue_group");
        Set<List<String>> cues = cueGroup == null ? Set.of() : cues(entry.path("cues"), sets, shared, normalizer);
        Set<List<String>> weakCues = weakCueGroup == null ? Set.of() : cues(entry.path("weak_cues"), sets, shared, normalizer);
        everyCue.addAll(cues);
        everyCue.addAll(weakCues);
        Set<String> notBefore = new LinkedHashSet<>();
        entry.path("not_before").forEach(word -> notBefore.add(word.asText().toLowerCase(Locale.ROOT)));
        String name = entry.path("name").asText(text);
        String detail = entry.path("detail").asText("");
        for (List<String> tokens : spellings(text, normalizer)) {
            byFirst.computeIfAbsent(tokens.get(0), first -> new ArrayList<>())
                    .add(new Entry(tokens, name, detail, alone, cues, cueGroup, weakCues, weakCueGroup, Set.copyOf(notBefore)));
            if (alone != null && tokens.size() == 1) {
                ownWords.add(tokens.get(0));
            }
        }
    }

    /** The words of the entries of one word that are reported without a cue. */
    Set<String> ownWords() {
        return ownWords;
    }

    /** Every cue of the list, as match tokens. */
    Set<List<String>> everyCue() {
        return everyCue;
    }

    /**
     * The names that start at {@code start} of the text {@code text}.
     *
     * @param texts  the tokens of each text of the listing or design
     * @param beside the tokens of other texts of the same listing or design, asked for only when a name needs a cue the texts do not hold
     * @param layout in prose a cue counts only near the name (ADR-144)
     */
    void find(List<List<String>> texts, Supplier<List<List<String>>> beside, int text, int start, Layout layout, List<Found> found) {
        List<String> tokens = texts.get(text);
        for (Entry entry : byFirst.getOrDefault(tokens.get(start), List.of())) {
            int end = start + entry.tokens().size();
            if (end > tokens.size() || !tokens.subList(start, end).equals(entry.tokens())
                    || end < tokens.size() && entry.notBefore().contains(tokens.get(end))) {
                continue;
            }
            FamousNames.Group group = entry.cueGroup() != null && stands(entry.cues(), texts, beside, text, start, end, layout) ? entry.cueGroup()
                    : entry.weakCueGroup() != null && stands(entry.weakCues(), texts, beside, text, start, end, layout) ? entry.weakCueGroup() : entry.alone();
            if (group != null) {
                found.add(new Found(group, start, end, entry.name(), entry.detail()));
            }
        }
    }

    /** Whether one of the cues stands in any text of the listing or design, outside the name itself. */
    private static boolean stands(Set<List<String>> cues, List<List<String>> texts, Supplier<List<List<String>>> beside, int text, int start, int end,
                                  Layout layout) {
        if (layout.inProse(text)) {
            List<String> near = layout.near(texts.get(text), start, end);
            int from = layout.from(start);
            return cues.stream().anyMatch(cue -> holds(near, cue, start - from, end - from));
        }
        for (int i = 0; i < texts.size(); i++) {
            for (List<String> cue : cues) {
                if (holds(texts.get(i), cue, i == text ? start : -1, i == text ? end : -1)) {
                    return true;
                }
            }
        }
        for (List<String> other : beside.get()) {
            for (List<String> cue : cues) {
                if (holds(other, cue, -1, -1)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean holds(List<String> tokens, List<String> phrase, int start, int end) {
        for (int i = 0; i + phrase.size() <= tokens.size(); i++) {
            if ((i + phrase.size() <= start || i >= end) && tokens.subList(i, i + phrase.size()).equals(phrase)) {
                return true;
            }
        }
        return false;
    }
}
