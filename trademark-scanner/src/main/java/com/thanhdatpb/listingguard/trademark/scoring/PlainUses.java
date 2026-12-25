package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The list {@code plain-uses.vN.json} of ADR-139: words that name goods beside certain words ("hard shell" case), and everyday words that are read in their
 * plain sense beside another one ("apple picking"). Written by hand, unverified: it says how the words are read, never that a mark is free.
 */
final class PlainUses {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Goods: a word of {@code near} within {@link #nearWords} words. A plain sense: a word of {@code after} right after, or of {@code before} right before. */
    private record Use(List<String> words, Set<String> near, Set<String> after, Set<String> before) {
    }

    private final List<Use> uses = new ArrayList<>();
    private int nearWords;

    private PlainUses() {
    }

    static PlainUses load(String resource, TextNormalizer normalizer) {
        PlainUses list = new PlainUses();
        try (InputStream in = PlainUses.class.getResourceAsStream("/matching/" + resource)) {
            if (in == null) {
                throw new TrademarkRulesetException("The list of plain uses '" + resource + "' is not in this build");
            }
            JsonNode document = JSON.readTree(in.readAllBytes());
            list.nearWords = document.path("near_words").asInt();
            for (String section : List.of("goods", "plain")) {
                for (JsonNode item : document.path(section)) {
                    List<String> words = normalizer.tokenTexts(item.path("words").asText());
                    if (words.isEmpty()) {
                        throw new TrademarkRulesetException(resource + " has an entry without a word");
                    }
                    list.uses.add(new Use(words, words(resource, item.path("near"), normalizer), words(resource, item.path("after"), normalizer),
                            words(resource, item.path("before"), normalizer)));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + resource, e);
        }
        if (list.uses.isEmpty() || list.nearWords < 1) {
            throw new TrademarkRulesetException("The list of plain uses '" + resource + "' has no entry or no near_words");
        }
        return list;
    }

    private static Set<String> words(String resource, JsonNode written, TextNormalizer normalizer) {
        Set<String> words = new LinkedHashSet<>();
        for (JsonNode item : written) {
            List<String> tokens = normalizer.tokenTexts(item.asText());
            if (tokens.size() != 1) {
                throw new TrademarkRulesetException(resource + ": '" + item.asText() + "' is not one word");
            }
            words.add(tokens.get(0));
        }
        return words;
    }

    /** The word beside the tokens from {@code start} up to {@code end} that reads them as goods or in their plain sense; null when none stands. */
    String word(List<String> tokens, int start, int end) {
        List<String> span = tokens.subList(start, end);
        for (Use use : uses) {
            if (!same(use.words(), span)) {
                continue;
            }
            if (end < tokens.size() && holds(use.after(), tokens.get(end))) {
                return tokens.get(end);
            }
            if (start > 0 && holds(use.before(), tokens.get(start - 1))) {
                return tokens.get(start - 1);
            }
            for (int i = Math.max(0, start - nearWords); i < Math.min(tokens.size(), end + nearWords); i++) {
                if ((i < start || i >= end) && holds(use.near(), tokens.get(i))) {
                    return tokens.get(i);
                }
            }
        }
        return null;
    }

    /** The same words, the last one also in its plural with "s". */
    private static boolean same(List<String> words, List<String> span) {
        int last = words.size() - 1;
        return words.size() == span.size() && words.subList(0, last).equals(span.subList(0, last))
                && (span.get(last).equals(words.get(last)) || span.get(last).equals(words.get(last) + "s"));
    }

    /** Whether the set holds the word, or the word without its plural "s". */
    private static boolean holds(Set<String> words, String word) {
        return words.contains(word) || word.endsWith("s") && words.contains(word.substring(0, word.length() - 1));
    }
}
