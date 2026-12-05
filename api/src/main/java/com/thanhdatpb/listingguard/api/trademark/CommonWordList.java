package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The common English word lists of the trademark noise reduction (ADR-082 §1.1): reference data of no client, one list per
 * version, added once and never changed. A list is accepted only when it is the one a ruleset names by SHA-256.
 */
@Component
public class CommonWordList {

    private static final long MAX_BYTES = 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public CommonWordList(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    public record LoadResult(int words, boolean inserted) { }

    /** The stored words of a list version; empty when it was never loaded. */
    public Set<String> stored(String listVersion) {
        return new LinkedHashSet<>(jdbc.queryForList(
                "SELECT word FROM common_english_words WHERE list_version = ?", String.class, listVersion));
    }

    /**
     * Stores the list a ruleset names, from a local file of one word a line.
     *
     * @return the number of words and whether the list was inserted
     * @throws IllegalArgumentException when the file is not that list, or a word is not in the catalog's match form
     */
    public LoadResult load(Path file, TrademarkRuleset ruleset) {
        NoiseReduction noise = ruleset.noise();
        if (!noise.declared()) {
            throw new IllegalArgumentException("The ruleset " + ruleset.version() + " has no noise_reduction section.");
        }
        byte[] data = read(file);
        String found = sha256(data);
        if (!found.equals(noise.listSha256())) {
            throw new IllegalArgumentException("The file has SHA-256 " + found + "; the ruleset " + ruleset.version()
                    + " names " + noise.listSha256() + " (list " + noise.listVersion() + ").");
        }
        TextNormalizer normalizer = new TextNormalizer(ruleset.normalization());
        List<String> words = new String(data, StandardCharsets.UTF_8).lines().toList();
        for (String word : words) {
            if (word.isEmpty() || !normalizer.normalizeMark(word).equals(word)) {
                throw new IllegalArgumentException("The list holds a line that is not one word in the catalog's match form.");
            }
        }
        // the canonical form: sorted, no word twice; the pinned SHA-256 of the file is then also that of the stored words
        if (!NoiseReduction.sha256Of(new LinkedHashSet<>(words)).equals(found)) {
            throw new IllegalArgumentException("The list is not sorted, repeats a word or does not end each line with LF.");
        }
        return transactions.execute(status -> {
            jdbc.execute("LOCK TABLE common_english_words IN SHARE ROW EXCLUSIVE MODE");
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM common_english_words)", Boolean.class))) {
                if (!NoiseReduction.sha256Of(stored(noise.listVersion())).equals(found)) {
                    throw new IllegalArgumentException("The common_english_words table already contains data and does not match "
                            + noise.listVersion() + ". No words were changed.");
                }
                return new LoadResult(words.size(), false);
            }
            List<Object[]> rows = new ArrayList<>(words.size());
            words.forEach(word -> rows.add(new Object[] {noise.listVersion(), word}));
            jdbc.batchUpdate("INSERT INTO common_english_words (list_version, word) VALUES (?, ?)", rows);
            return new LoadResult(words.size(), true);
        });
    }

    private static byte[] read(Path file) {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > MAX_BYTES) {
                throw new IllegalArgumentException("Not a word list file of at most 1 MB: " + file);
            }
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read " + file, e);
        }
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
