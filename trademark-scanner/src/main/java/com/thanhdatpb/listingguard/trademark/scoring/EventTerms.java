package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Protected event terms from {@code event-terms.v1.json}.
 *
 * <p>These findings are independent of a catalog match: a listing that says "Super Bowl" is
 * actionable even when the register has no matching record. Terms are matched as whole phrases.
 * The JSON's {@code suggested_level} is the default; two entries carry a context condition
 * ("World Cup" needs a soccer/2026 cue, "Sweet Sixteen" needs a basketball cue).</p>
 */
public final class EventTerms {

    public static final String RESOURCE = "/matching/event-terms.v1.json";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final TextNormalizer normalizer;
    private final List<Term> terms;

    public record Term(String term, String event, String owner, Step5Level level,
                       boolean needsLookup, String note, List<String> tokens) {
        public Term {
            tokens = List.copyOf(tokens);
        }
    }

    public record EventMatch(Term term, int start, int endExclusive, Step5Level level) {
    }

    private EventTerms(TextNormalizer normalizer, List<Term> terms) {
        this.normalizer = normalizer;
        this.terms = List.copyOf(terms);
    }

    public static EventTerms shipped(TextNormalizer normalizer) {
        try (InputStream in = EventTerms.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing event-term resource: " + RESOURCE);
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), normalizer);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + RESOURCE, e);
        }
    }

    public static EventTerms parse(String jsonText, TextNormalizer normalizer) {
        try {
            JsonNode root = JSON.readTree(jsonText);
            List<Term> terms = new ArrayList<>();
            for (JsonNode item : root.path("items")) {
                String event = item.path("event").asText("");
                String owner = item.path("owner").asText("");
                Step5Level level = level(item.path("suggested_level").asText("Nên xem"));
                boolean needsLookup = item.path("needs_lookup").asBoolean(true);
                String note = item.path("note").asText("");
                for (JsonNode termNode : item.path("terms")) {
                    String term = termNode.asText("");
                    List<String> tokens = normalizer.tokenTexts(term);
                    if (term.isBlank() || tokens.isEmpty()) {
                        continue;
                    }
                    terms.add(new Term(term, event, owner, level, needsLookup, note, tokens));
                }
            }
            if (terms.isEmpty()) {
                throw new IllegalArgumentException("event-term resource has no terms");
            }
            terms.sort(Comparator.comparingInt((Term term) -> term.tokens().size()).reversed()
                    .thenComparing(Term::term));
            return new EventTerms(normalizer, terms);
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("Invalid event-term resource", e);
        }
    }

    /** Every word of every term and of its owner, in match form (ADR-134). */
    Set<String> words() {
        Set<String> words = new HashSet<>();
        terms.forEach(term -> {
            words.addAll(term.tokens());
            words.addAll(normalizer.tokenTexts(term.owner()));
        });
        return words;
    }

    /** All non-overlapping event matches in one field. Longer terms win over their sub-phrases. */
    public List<EventMatch> find(List<String> tokens) {
        return find(tokens, List.of());
    }

    /** {@link #find(List)} where the condition of a term may also be met in {@code others}, the other texts of the same listing (ADR-115). */
    public List<EventMatch> find(List<String> tokens, List<List<String>> others) {
        List<List<String>> texts = new ArrayList<>(List.of(tokens));
        texts.addAll(others);
        List<EventMatch> candidates = new ArrayList<>();
        for (Term term : terms) {
            Optional<Step6Lexicons.Span> span = Step6Lexicons.findPhrase(tokens, term.tokens(), -1, -1);
            if (span.isEmpty()) {
                continue;
            }
            Step6Lexicons.Span found = span.get();
            if (!contextAllows(term, texts)) {
                continue;
            }
            candidates.add(new EventMatch(term, found.start(), found.endExclusive(), levelFor(term, texts)));
        }
        candidates.sort(Comparator.comparingInt(EventMatch::start)
                .thenComparing(match -> match.endExclusive() - match.start(), Comparator.reverseOrder()));
        List<EventMatch> accepted = new ArrayList<>();
        for (EventMatch candidate : candidates) {
            boolean overlaps = accepted.stream().anyMatch(existing ->
                    candidate.start() < existing.endExclusive() && existing.start() < candidate.endExclusive());
            if (!overlaps) {
                accepted.add(candidate);
            }
        }
        return List.copyOf(accepted);
    }

    private boolean contextAllows(Term term, List<List<String>> texts) {
        String key = term.term().toLowerCase(Locale.ROOT);
        if (key.equals("world cup")) {
            return hasAny(texts, "soccer", "fifa", "2026", "football");
        }
        return true;
    }

    private Step5Level levelFor(Term term, List<List<String>> texts) {
        String key = term.term().toLowerCase(Locale.ROOT);
        if (key.equals("sweet sixteen")) {
            return hasAny(texts, "basketball", "ncaa", "march madness", "tournament")
                    ? Step5Level.REVIEW : Step5Level.OK;
        }
        if (key.equals("mardi gras")) {
            return Step5Level.OK;
        }
        return term.level();
    }

    private boolean hasAny(List<List<String>> texts, String... values) {
        for (String value : values) {
            List<String> cue = normalizer.tokenTexts(value);
            if (!cue.isEmpty() && texts.stream().anyMatch(tokens -> Step6Lexicons.findPhrase(tokens, cue, -1, -1).isPresent())) {
                return true;
            }
        }
        return false;
    }

    private static Step5Level level(String vietnamese) {
        return switch (vietnamese) {
            case "Cần sửa ngay" -> Step5Level.FIX_NOW;
            case "Nên xem" -> Step5Level.REVIEW;
            case "Ổn" -> Step5Level.OK;
            default -> throw new IllegalArgumentException("unknown event level: " + vietnamese);
        };
    }
}
