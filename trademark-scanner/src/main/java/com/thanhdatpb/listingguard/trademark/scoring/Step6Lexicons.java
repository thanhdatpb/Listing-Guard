package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The step-6 context lexicons (v1.2), loaded once and matched as whole words/phrases.
 *
 * <p>A cue is used only when it appears in the same field as the mark and does not contain the
 * mark itself. The class stores normalized token lists; callers pass normalized listing tokens.
 * The data stays in the versioned JSON resource so a cue change is a data review, not a code
 * change.</p>
 */
public final class Step6Lexicons {

    public static final String RESOURCE = "/matching/step6-context-lexicons.v1.2.json";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final TextNormalizer normalizer;
    private final Map<String, Entry> entries;
    private final List<List<String>> genericOwnerCues;

    public record Entry(String mark, List<List<String>> ordinaryCues, List<List<String>> ownerCues,
                        boolean apparelRisk, boolean famousMark, boolean famousInApparel) {
        public Entry {
            ordinaryCues = List.copyOf(ordinaryCues);
            ownerCues = List.copyOf(ownerCues);
        }
    }

    private Step6Lexicons(TextNormalizer normalizer, Map<String, Entry> entries,
                          List<List<String>> genericOwnerCues) {
        this.normalizer = normalizer;
        this.entries = Map.copyOf(entries);
        this.genericOwnerCues = List.copyOf(genericOwnerCues);
    }

    public static Step6Lexicons shipped(TextNormalizer normalizer) {
        try (InputStream in = Step6Lexicons.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing step-6 lexicon resource: " + RESOURCE);
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), normalizer);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + RESOURCE, e);
        }
    }

    public static Step6Lexicons parse(String jsonText, TextNormalizer normalizer) {
        try {
            JsonNode root = JSON.readTree(jsonText);
            Map<String, Entry> entries = new LinkedHashMap<>();
            for (JsonNode word : root.path("words")) {
                String mark = normalizer.normalizeMark(word.path("mark").asText());
                if (mark.isBlank()) {
                    continue;
                }
                entries.put(mark, new Entry(word.path("mark").asText(),
                        cues(word.path("ordinary_meaning_cues"), normalizer),
                        cues(word.path("owner_cues"), normalizer),
                        word.path("apparel_risk").asBoolean(false),
                        word.path("famous_mark").asBoolean(false),
                        word.path("famous_in_apparel").asBoolean(false)));
            }
            if (entries.isEmpty()) {
                throw new IllegalArgumentException("step-6 lexicon has no words");
            }
            List<List<String>> genericOwner = cues(root.path("generic_owner_cues"), normalizer);
            return new Step6Lexicons(normalizer, entries, genericOwner);
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("Invalid step-6 context lexicon", e);
        }
    }

    public Optional<Entry> entry(String normalizedMark) {
        return Optional.ofNullable(entries.get(normalizedMark));
    }

    public List<List<String>> genericOwnerCues() {
        return genericOwnerCues;
    }

    /** The first ordinary-meaning cue in the listing, excluding the match span and the mark itself. */
    public Optional<String> ordinaryCue(Entry entry, List<String> tokens, int markStart, int markEndExclusive) {
        return cue(entry.ordinaryCues(), tokens, entry.mark(), markStart, markEndExclusive);
    }

    /** The first owner cue (specific or generic) in the listing, excluding the match span. */
    public Optional<String> ownerCue(Entry entry, List<String> tokens, int markStart, int markEndExclusive) {
        return cue(entry.ownerCues(), tokens, entry.mark(), markStart, markEndExclusive)
                .or(() -> cue(genericOwnerCues, tokens, entry.mark(), markStart, markEndExclusive));
    }

    private Optional<String> cue(List<List<String>> cues, List<String> tokens, String mark,
                                 int markStart, int markEndExclusive) {
        List<String> markTokens = normalizer.tokenTexts(mark);
        for (List<String> cue : cues) {
            if (cue.isEmpty() || containsAny(cue, markTokens)) {
                continue;
            }
            Optional<Span> found = findPhrase(tokens, cue, markStart, markEndExclusive);
            if (found.isPresent()) {
                return Optional.of(String.join(" ", cue));
            }
        }
        return Optional.empty();
    }

    static Optional<Span> findPhrase(List<String> tokens, List<String> phrase,
                                     int excludeStart, int excludeEndExclusive) {
        if (phrase.isEmpty()) {
            return Optional.empty();
        }
        for (int start = 0; start + phrase.size() <= tokens.size(); start++) {
            int end = start + phrase.size();
            if (end > excludeStart && start < excludeEndExclusive) {
                continue;
            }
            boolean matches = true;
            for (int offset = 0; offset < phrase.size(); offset++) {
                if (!tokenEquals(tokens.get(start + offset), phrase.get(offset))) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return Optional.of(new Span(start, end));
            }
        }
        return Optional.empty();
    }

    static boolean containsAny(List<String> phrase, List<String> terms) {
        for (String part : phrase) {
            for (String term : terms) {
                if (tokenEquals(part, term)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Token equality with a small plural fold so a cue "horse" also sees "horses". */
    static boolean tokenEquals(String left, String right) {
        if (left.equals(right)) {
            return true;
        }
        return singular(left).equals(right) || singular(right).equals(left);
    }

    static String singular(String token) {
        if (token.endsWith("ies") && token.length() >= 4) {
            return token.substring(0, token.length() - 3) + "y";
        }
        if (token.endsWith("es") && token.length() >= 3) {
            return token.substring(0, token.length() - 2);
        }
        if (token.endsWith("s") && token.length() >= 2) {
            return token.substring(0, token.length() - 1);
        }
        return token;
    }

    private static List<List<String>> cues(JsonNode array, TextNormalizer normalizer) {
        List<List<String>> cues = new ArrayList<>();
        for (JsonNode node : array) {
            List<String> tokens = normalizer.tokenTexts(node.asText());
            if (!tokens.isEmpty()) {
                cues.add(List.copyOf(tokens));
            }
        }
        return List.copyOf(cues);
    }

    /** A half-open token span. */
    public record Span(int start, int endExclusive) {
    }
}
