package com.thanhdatpb.listingguard.api.console.bulk;

import com.thanhdatpb.listingguard.input.BuiltinAdapterCatalog;
import com.thanhdatpb.listingguard.input.ConfiguredCsvAdapter;
import com.thanhdatpb.listingguard.input.ListingInputAdapter;
import java.util.List;
import java.util.Optional;

/** Which of the built-in CSV adapters a file is in, found by its header: the periodic re-audit reads a file of a known export through the adapter of it. */
public final class CsvAdapters {

    private static final List<ListingInputAdapter> ADAPTERS = BuiltinAdapterCatalog.adapters();

    private CsvAdapters() {
    }

    /** The built-in CSV adapter whose columns the header holds (the one with most columns when several do), or empty. */
    public static Optional<ConfiguredCsvAdapter> adapterFor(String text) {
        ConfiguredCsvAdapter best = null;
        int bestColumns = -1;
        for (ListingInputAdapter adapter : ADAPTERS) {
            if (!(adapter instanceof ConfiguredCsvAdapter csv)) {
                continue;
            }
            List<String> header = headerOf(text, csv.delimiter());
            ListingInputAdapter.Detection detection = csv.detect(header);
            if (detection.supported() && detection.matchedColumns() > bestColumns) {
                best = csv;
                bestColumns = detection.matchedColumns();
            }
        }
        return Optional.ofNullable(best);
    }

    private static List<String> headerOf(String text, char delimiter) {
        try {
            List<DelimitedText.Row> rows = DelimitedText.parse(firstRecord(text), delimiter).rows();
            return rows.isEmpty() ? List.of() : rows.get(0).cells().stream().map(String::trim).toList();
        } catch (DelimitedText.FormatException e) {
            return List.of();
        }
    }

    /** The text up to the end of its first record (a quoted cell may hold line breaks), so a header is read without parsing the file. */
    private static String firstRecord(String text) {
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (!quoted && (c == '\n' || c == '\r')) {
                return text.substring(0, i);
            }
        }
        return text;
    }
}
