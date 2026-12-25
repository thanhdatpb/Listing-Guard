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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * The list {@code historic-names.vN.jsonl.gz} of ADR-139: people who died before 1930, places, and names whose estate still enforces them, from Wikidata. A mark
 * on a word of such a full name is read as part of the name. Every entry is unverified.
 */
final class HistoricNames {

    private static final ObjectMapper JSON = new ObjectMapper();

    private record Entry(List<String> tokens, String name, boolean estate) {
    }

    /** The first token of a text to the entries that begin with it. */
    private final Map<String, List<Entry>> byFirst = new HashMap<>();

    private HistoricNames() {
    }

    static HistoricNames load(String resource, TextNormalizer normalizer) {
        HistoricNames list = new HistoricNames();
        try (InputStream in = HistoricNames.class.getResourceAsStream("/matching/" + resource)) {
            if (in == null) {
                throw new TrademarkRulesetException("The list of historic names '" + resource + "' is not in this build");
            }
            BufferedReader lines = new BufferedReader(new InputStreamReader(new GZIPInputStream(in), StandardCharsets.UTF_8));
            // the first line says what the list is
            lines.readLine();
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                list.add(JSON.readTree(line), normalizer);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + resource, e);
        }
        if (list.byFirst.isEmpty()) {
            throw new TrademarkRulesetException("The list of historic names '" + resource + "' has no entry");
        }
        return list;
    }

    private void add(JsonNode entry, TextNormalizer normalizer) {
        String name = entry.path("name").asText();
        boolean estate = switch (entry.path("kind").asText()) {
            case "person", "place" -> false;
            case "estate" -> true;
            default -> throw new TrademarkRulesetException("A list of historic names gives '" + name + "' an unknown kind");
        };
        List<String> written = new ArrayList<>();
        written.add(name);
        entry.path("also").forEach(other -> written.add(other.asText()));
        written.addAll(written.stream().map(text -> text.replace("-", "")).toList());
        for (String text : new LinkedHashSet<>(written)) {
            List<String> tokens = normalizer.tokenTexts(text);
            if (!tokens.isEmpty()) {
                byFirst.computeIfAbsent(tokens.get(0), first -> new ArrayList<>()).add(new Entry(tokens, name, estate));
            }
        }
    }

    /** Every name of the list in these tokens, by the token it begins at. */
    List<FamousNames.Historic> find(List<String> tokens) {
        List<FamousNames.Historic> found = new ArrayList<>();
        for (int start = 0; start < tokens.size(); start++) {
            for (Entry entry : byFirst.getOrDefault(tokens.get(start), List.of())) {
                int end = start + entry.tokens().size();
                if (end <= tokens.size() && tokens.subList(start, end).equals(entry.tokens())) {
                    found.add(new FamousNames.Historic(entry.name(), entry.estate(), start, end));
                }
            }
        }
        return found;
    }
}
