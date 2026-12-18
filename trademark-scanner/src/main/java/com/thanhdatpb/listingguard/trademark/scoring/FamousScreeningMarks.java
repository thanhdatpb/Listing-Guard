package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Names in the shipped screening lexicon; membership is not proof of registration or ownership. */
final class FamousScreeningMarks {
    private final Set<String> names;

    FamousScreeningMarks(Collection<String> names) {
        this.names = names.stream().map(name -> name.toLowerCase(Locale.ROOT).strip())
                .filter(name -> !name.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    boolean contains(String normalizedMark) {
        return normalizedMark != null && names.contains(normalizedMark.toLowerCase(Locale.ROOT));
    }

    static FamousScreeningMarks shipped() {
        return Holder.INSTANCE;
    }

    private static final class Holder {
        private static final FamousScreeningMarks INSTANCE = load();
    }

    private static FamousScreeningMarks load() {
        String path = "/" + CommonWordFilter.FAMOUS_MARKS_RESOURCE;
        try (InputStream in = FamousScreeningMarks.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Missing screening marks: " + path);
            return new FamousScreeningMarks(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#")).toList());
        } catch (IOException error) {
            throw new UncheckedIOException("Cannot read screening marks: " + path, error);
        }
    }
}
