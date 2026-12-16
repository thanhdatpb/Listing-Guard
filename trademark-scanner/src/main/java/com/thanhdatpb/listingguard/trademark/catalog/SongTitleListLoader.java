package com.thanhdatpb.listingguard.trademark.catalog;

import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Loads a UTF-8 CSV title reference list with {@code title,artist,source} columns. */
public final class SongTitleListLoader {

    private SongTitleListLoader() {
    }

    public static SongLyricLookup load(Reader input, TextNormalizer normalizer) throws IOException {
        if (input == null || normalizer == null) {
            throw new IllegalArgumentException("input and normalizer are required");
        }

        BufferedReader reader = input instanceof BufferedReader buffered ? buffered : new BufferedReader(input);
        String headerLine = reader.readLine();
        if (headerLine == null) {
            throw new IOException("song title list is empty");
        }
        List<String> header = parseRow(headerLine.replaceFirst("^\\uFEFF", ""), 1);
        if (!header.stream().map(String::strip).map(value -> value.toLowerCase(Locale.ROOT)).toList()
                .equals(List.of("title", "artist", "source"))) {
            throw new IOException("song title list header must be title,artist,source");
        }

        Map<String, List<SongLyricEntry>> index = new LinkedHashMap<>();
        String line;
        int lineNumber = 1;
        while ((line = reader.readLine()) != null) {
            lineNumber++;
            if (line.isBlank()) {
                continue;
            }
            List<String> row = parseRow(line, lineNumber);
            if (row.size() != 3 || row.stream().anyMatch(String::isBlank)) {
                throw new IOException("song title list line " + lineNumber
                        + " must contain non-empty title, artist, and source fields");
            }
            String title = row.get(0).strip();
            String normalized = normalizer.normalizeMark(title);
            if (normalized.isEmpty()) {
                throw new IOException("song title list line " + lineNumber + " has an empty normalized title");
            }
            SongLyricEntry entry = new SongLyricEntry(title, row.get(1).strip(),
                    SongLyricEntry.Kind.TITLE, row.get(2).strip());
            index.computeIfAbsent(normalized, ignored -> new ArrayList<>()).add(entry);
        }

        Map<String, List<SongLyricEntry>> immutableIndex = new LinkedHashMap<>();
        index.forEach((normalized, entries) -> immutableIndex.put(normalized, List.copyOf(entries)));
        return forms -> findMatches(forms, immutableIndex);
    }

    private static Map<String, List<SongLyricEntry>> findMatches(
            Collection<String> forms, Map<String, List<SongLyricEntry>> index) {
        if (forms == null || forms.isEmpty()) {
            return Map.of();
        }
        Map<String, List<SongLyricEntry>> matches = new LinkedHashMap<>();
        for (String form : forms) {
            List<SongLyricEntry> entries = index.get(form);
            if (entries != null) {
                matches.put(form, entries);
            }
        }
        return matches;
    }

    private static List<String> parseRow(String line, int lineNumber) throws IOException {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean closedQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char current = line.charAt(i);
            if (quoted) {
                if (current == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                        closedQuote = true;
                    }
                } else {
                    field.append(current);
                }
            } else if (current == ',') {
                fields.add(field.toString());
                field.setLength(0);
                closedQuote = false;
            } else if (current == '"' && field.length() == 0 && !closedQuote) {
                quoted = true;
            } else if (closedQuote && !Character.isWhitespace(current)) {
                throw new IOException("invalid CSV after quoted field on line " + lineNumber);
            } else {
                field.append(current);
            }
        }
        if (quoted) {
            throw new IOException("unterminated quoted field on line " + lineNumber);
        }
        fields.add(field.toString());
        return fields;
    }
}
