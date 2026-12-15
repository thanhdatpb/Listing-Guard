package com.thanhdatpb.listingguard.trademark.index;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Index benchmark on 3,000,000 synthetic marks (ADR-095, Step 3).
 *
 * <p>Compiled and run only by the {@code bench} profile, never by a normal test run. One mark in 20 is a
 * multi-token mark (2 to 6 tokens); the others are single tokens. The listing scan is the full path a scan
 * takes over one listing text: every 1- to 6-token window is looked up exactly, then every token goes through
 * the full exact + fuzzy + phonetic candidate union. {@link #fullListingScan()} samples one scan, so the
 * JMH JSON result carries the p50/p95 written to {@code docs/matching/baseline.md}.
 *
 * <p>Exact and fuzzy lookups are average-time benchmarks: a single lookup is too short to sample.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 1, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(value = 1, jvmArgs = {"-Xms4g", "-Xmx4g", "-XX:+AlwaysPreTouch"})
@State(Scope.Benchmark)
public class TrademarkIndexBenchmark {

    private static final int MARKS = 3_000_000;
    private static final int LISTING_TOKENS = 60;
    private static final int PHONETIC_POSTINGS_CAP = 128;
    private static final int POW26_4 = 26 * 26 * 26 * 26;
    private static final int POW26_3 = 26 * 26 * 26;
    private static final int POW26_2 = 26 * 26;
    private static final int POW26_1 = 26;

    private FuzzyTrademarkIndex index;
    private String exactToken;
    private String fuzzyToken;
    private String[] listing;
    private String[][] listingPhoneticKeys;
    private CommonWordFilter commonWords;

    @Setup(Level.Trial)
    public void setUp() {
        long started = System.nanoTime();
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        int extraToken = 0;
        for (int id = 0; id < MARKS; id++) {
            if (id % 20 == 0) {
                int width = 2 + (id / 20) % 5; // 2..6 tokens
                List<String> tokens = new ArrayList<>(width);
                for (int i = 0; i < width; i++) {
                    tokens.add(syntheticToken(MARKS + extraToken++));
                }
                builder.addMark(id, tokens);
            } else {
                builder.addMark(id, List.of(syntheticToken(id)));
            }
        }
        index = builder.build(1);
        builder = null; // measured heap below is the index, not the build scaffolding
        System.gc();

        exactToken = syntheticToken(1);
        fuzzyToken = mutate(syntheticToken(2));
        listing = listing();
        listingPhoneticKeys = new String[listing.length][];
        for (int i = 0; i < listing.length; i++) {
            listingPhoneticKeys[i] = PhoneticIndex.keysArray(listing[i]);
        }
        commonWords = CommonWordFilter.shipped();

        FuzzyTrademarkIndex.CandidateStats uncappedStats = new FuzzyTrademarkIndex.CandidateStats();
        FuzzyTrademarkIndex.CandidateStats cappedStats = new FuzzyTrademarkIndex.CandidateStats();
        for (int i = 0; i < listing.length; i++) {
            index.candidateRecordIds(listing[i], null, listingPhoneticKeys[i], commonWords,
                    4, Integer.MAX_VALUE, uncappedStats);
            index.candidateRecordIds(listing[i], null, listingPhoneticKeys[i], commonWords,
                    4, PHONETIC_POSTINGS_CAP, cappedStats);
        }

        Runtime runtime = Runtime.getRuntime();
        long buildMillis = (System.nanoTime() - started) / 1_000_000;
        System.out.printf("%n[bench] marks=%d tokens=%d keys=%d records=%d buildMs=%d%n",
                MARKS, index.numTokens(), index.numKeys(), index.numRecords(), buildMillis);
        System.out.printf("[bench] heap max=%d MB usedAfterBuild=%d MB%n",
                runtime.maxMemory() / (1024 * 1024),
                (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024));
        System.out.printf("[bench] exactToken hits=%d fuzzyToken hits=%d listingTokens=%d%n",
                index.exactLookup(exactToken).length, index.fuzzyTokenLookup(fuzzyToken).size(),
                listing.length);
        printCandidateStats("uncapped", uncappedStats);
        printCandidateStats("capped", cappedStats);
    }

    @Benchmark
    public int exactLookup() {
        return index.exactLookup(exactToken).length;
    }

    @Benchmark
    public int fuzzyLookup() {
        return index.fuzzyTokenLookup(fuzzyToken).size();
    }

    /**
     * One listing: every 1- to 6-token window looked up exactly, then every token goes through the
     * exact + symmetric-delete fuzzy + phonetic candidate union. Sampled so the result has p50/p95 per listing.
     */
    @Benchmark
    @BenchmarkMode(Mode.SampleTime)
    public long fullListingScan() {
        long found = 0;
        for (int width = 1; width <= 6; width++) {
            for (int start = 0; start + width <= listing.length; start++) {
                StringBuilder key = new StringBuilder(48);
                for (int i = 0; i < width; i++) {
                    if (i > 0) {
                        key.append(' ');
                    }
                    key.append(listing[start + i]);
                }
                found += index.exactLookup(key.toString()).length;
            }
        }
        for (int i = 0; i < listing.length; i++) {
            found += index.candidateRecordIds(listing[i], null, listingPhoneticKeys[i], commonWords,
                    4, PHONETIC_POSTINGS_CAP, null).length;
        }
        return found;
    }

    private static double perToken(long count, long tokens) {
        return tokens == 0 ? 0.0 : (double) count / tokens;
    }

    private static void printCandidateStats(String label, FuzzyTrademarkIndex.CandidateStats stats) {
        System.out.printf("[bench] candidates/token %s exact=%d/%d=%.2f fuzzy=%d/%d=%.2f phonetic=%d/%d=%.2f "
                        + "phoneticLookups=%d cappedKeys=%d skippedExact=%d skippedShort=%d skippedCommon=%d%n",
                label, stats.exactCandidates(), stats.tokens(), perToken(stats.exactCandidates(), stats.tokens()),
                stats.fuzzyCandidates(), stats.tokens(), perToken(stats.fuzzyCandidates(), stats.tokens()),
                stats.phoneticCandidates(), stats.tokens(), perToken(stats.phoneticCandidates(), stats.tokens()),
                stats.phoneticLookups(), stats.phoneticKeysCapped(), stats.phoneticSkippedExact(),
                stats.phoneticSkippedShort(), stats.phoneticSkippedCommon());
    }

    /** A listing with exact marks, one-edit evasions and filler tokens, in a fixed order. */
    private static String[] listing() {
        List<String> tokens = new ArrayList<>(LISTING_TOKENS);
        for (int i = 0; i < 20; i++) {
            tokens.add(syntheticToken((long) i * 1000));
        }
        for (int i = 0; i < 20; i++) {
            tokens.add(mutate(syntheticToken((long) i * 1000 + 7)));
        }
        while (tokens.size() < LISTING_TOKENS) {
            tokens.add(tokens.size() % 2 == 0 ? "zzzzzzzz" : "yyyyyyyy");
        }
        return tokens.toArray(new String[0]);
    }

    /**
     * The token of a synthetic mark: {@code k} plus the five base-26 digits of {@code id}, so the token
     * is unique for {@code id < 26^5}. Six letters: fuzzy distance 1.
     */
    static String syntheticToken(long id) {
        long value = id % (POW26_4 * 26L);
        StringBuilder token = new StringBuilder(6).append('k');
        token.append((char) ('a' + (int) (value / POW26_4) % 26));
        token.append((char) ('a' + (int) (value / POW26_3) % 26));
        token.append((char) ('a' + (int) (value / POW26_2) % 26));
        token.append((char) ('a' + (int) (value / POW26_1) % 26));
        token.append((char) ('a' + (int) (value % 26)));
        return token.toString();
    }

    /** A one-insertion evasion of a token; the index holds no seven-letter token, so it cannot be exact. */
    static String mutate(String token) {
        return token + "q";
    }
}
