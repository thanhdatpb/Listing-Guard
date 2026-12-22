package com.thanhdatpb.listingguard.trademark.match;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The common-English-word filter of the sound-alike matcher (common-word-filter.v1.md, ADR-095 Step 4).
 *
 * <p>Data: SCOWL 2020.12.07 size 60, lower-case entries only, built by
 * {@code scripts/build-soundalike-common-words.py}; the famous single-token marks of
 * {@code famous-marks.v1.txt} are subtracted and the hand-curated slang of {@code slang-words.v1.txt} is
 * added. A word here is an ordinary English word, not a trademark conclusion: the filter is a screening
 * signal, and it is only applied to fuzzy and sound-alike candidates, never to an exact match.
 *
 * <p>Immutable and safe to share. Lookup is a binary search on a sorted {@code String[]}: no hash boxes,
 * no per-query allocation beyond the lower-case token.
 */
public final class CommonWordFilter {

    /** SCOWL size 60, lower-case entries only, built from the pinned release. */
    public static final String WORDS_RESOURCE = "matching/common-words-sco-s60-v1.txt";
    /** Famous single-token marks subtracted from the list. */
    public static final String FAMOUS_MARKS_RESOURCE = "matching/famous-marks.v1.txt";
    /** Hand-curated slang added to the list. */
    public static final String SLANG_RESOURCE = "matching/slang-words.v1.txt";

    private final String[] sortedWords;
    private final String[] sortedScowlWords;

    public CommonWordFilter(Collection<String> words) {
        this(words, words);
    }

    private CommonWordFilter(Collection<String> words, Collection<String> scowlWords) {
        Set<String> unique = new LinkedHashSet<>();
        for (String word : words) {
            String normalized = word == null ? "" : word.strip().toLowerCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                unique.add(normalized);
            }
        }
        String[] sorted = unique.toArray(new String[0]);
        Arrays.sort(sorted);
        this.sortedWords = sorted;

        Set<String> scowl = new LinkedHashSet<>();
        for (String word : scowlWords) {
            String normalized = word == null ? "" : word.strip().toLowerCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                scowl.add(normalized);
            }
        }
        String[] sortedScowl = scowl.toArray(new String[0]);
        Arrays.sort(sortedScowl);
        this.sortedScowlWords = sortedScowl;
    }

    private static final class Shipped {
        private static final CommonWordFilter INSTANCE = loadShipped();
    }

    /** The shipped filter: SCOWL size 60 lower-case, minus the famous marks, plus the slang supplement. */
    public static CommonWordFilter shipped() {
        return Shipped.INSTANCE;
    }

    private static CommonWordFilter loadShipped() {
        Set<String> scowlWords = read(WORDS_RESOURCE);
        Set<String> words = new LinkedHashSet<>(scowlWords);
        words.removeAll(read(FAMOUS_MARKS_RESOURCE));
        words.addAll(read(SLANG_RESOURCE));
        return new CommonWordFilter(words, scowlWords);
    }

    /** Whether the normalized token is an ordinary English word. */
    public boolean isCommonWord(String token) {
        if (token == null) {
            return false;
        }
        return Arrays.binarySearch(sortedWords, token.toLowerCase(Locale.ROOT)) >= 0;
    }

    /** Whether the normalized token is present in the pinned SCOWL list before famous marks are removed. */
    public boolean isScowlWord(String token) {
        if (token == null) {
            return false;
        }
        return Arrays.binarySearch(sortedScowlWords, token.toLowerCase(Locale.ROOT)) >= 0;
    }

    /** SHA-256 of the SCOWL words in the canonical form of {@code NoiseReduction.sha256Of}: sorted, one a line, each line ended by LF. */
    public String scowlSha256() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String word : sortedScowlWords) {
                digest.update(word.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The number of words in the filter, for tests and diagnostics. */
    public int size() {
        return sortedWords.length;
    }

    private static Set<String> read(String resource) {
        try (InputStream in = CommonWordFilter.class.getResourceAsStream("/" + resource)) {
            if (in == null) {
                throw new IllegalStateException("missing common-word resource: " + resource);
            }
            Set<String> words = new LinkedHashSet<>();
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            text.lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .forEach(words::add);
            return words;
        } catch (IOException e) {
            throw new UncheckedIOException("could not read " + resource, e);
        }
    }
}
