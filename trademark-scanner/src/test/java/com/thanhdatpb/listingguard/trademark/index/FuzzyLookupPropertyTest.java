package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.From;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.arbitraries.IntegerArbitrary;

/**
 * Property test (ADR-095 Step 3): for a fixed set of 2,000 random marks and random queries,
 * {@link FuzzyTrademarkIndex#fuzzyTokenLookup(String)} returns exactly the brute-force
 * Damerau-Levenshtein (optimal string alignment) set: every indexed token within the
 * length-adaptive distance budget of the query, and nothing else.
 *
 * <p>The brute-force distance is an independent implementation written in this test; it must agree
 * with the index on the definition (&le;4: exact, 5-8: d=1, &ge;9: d=2, budget by query length).
 */
class FuzzyLookupPropertyTest {

    private static final long SEED = 20261215L;
    private static final char[] ALPHABET = "aeioubcdfgklmnprstvxz".toCharArray();

    /** The index under test, built once from the 2,000 random marks. */
    private static final FuzzyTrademarkIndex INDEX = buildIndex();

    /** Token id -> token text of every fuzzy-indexed token (token ids are 0..numTokens-1). */
    private static final List<String> TOKENS = extractTokens(INDEX);

    private static FuzzyTrademarkIndex buildIndex() {
        Random random = new Random(SEED);
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        int recordId = 0;
        for (int i = 0; i < 2000; i++) {
            if (i % 10 == 9) {
                // every tenth mark has two words: the phrase key is exact-only, both tokens are fuzzy-indexed
                builder.addMark(recordId++, List.of(randomWord(random), randomWord(random)));
            } else {
                builder.addMark(recordId++, List.of(randomWord(random)));
            }
        }
        return builder.build(1);
    }

    private static List<String> extractTokens(FuzzyTrademarkIndex index) {
        List<String> tokens = new ArrayList<>(index.numTokens());
        for (int tokenId = 0; tokenId < index.numTokens(); tokenId++) {
            tokens.add(index.keyArena().getKey(tokenId));
        }
        return List.copyOf(tokens);
    }

    private static String randomWord(Random random) {
        int len = 3 + random.nextInt(12); // 3..14: all three distance buckets
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        return sb.toString();
    }

    /** Applies one random edit (substitute, insert, delete or transpose) to the string. */
    private static String oneRandomEdit(String word, Random random) {
        if (word.isEmpty()) {
            return String.valueOf(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        int pos = random.nextInt(word.length());
        int op = random.nextInt(4);
        return switch (op) {
            case 0 -> word.substring(0, pos) + ALPHABET[random.nextInt(ALPHABET.length)]
                    + word.substring(Math.min(pos + 1, word.length())); // substitute
            case 1 -> word.substring(0, pos) + ALPHABET[random.nextInt(ALPHABET.length)] + word.substring(pos); // insert
            case 2 -> word.substring(0, pos) + word.substring(Math.min(pos + 1, word.length())); // delete
            default -> { // transpose
                if (pos + 1 < word.length()) {
                    yield word.substring(0, pos) + word.charAt(pos + 1) + word.charAt(pos) + word.substring(pos + 2);
                }
                yield word.substring(0, pos - 1) + word.charAt(pos) + word.charAt(pos - 1);
            }
        };
    }

    private static String perturbed(String word, int edits, long seed) {
        Random random = new Random(seed);
        String result = word;
        for (int i = 0; i < edits; i++) {
            result = oneRandomEdit(result, random);
        }
        return result;
    }

    @Provide
    Arbitrary<String> queries() {
        IntegerArbitrary tokenIndex = Arbitraries.integers().between(0, TOKENS.size() - 1);
        IntegerArbitrary editCount = Arbitraries.integers().between(0, 3);
        Arbitrary<Long> seed = Arbitraries.longs();
        Arbitrary<String> nearMisses = Combinators.combine(tokenIndex, editCount, seed)
                .as((i, n, s) -> perturbed(TOKENS.get(i), n, s));
        Arbitrary<String> noise = Arbitraries.strings()
                .withChars(new String(ALPHABET))
                .ofMinLength(1)
                .ofMaxLength(14);
        return Arbitraries.oneOf(nearMisses, noise);
    }

    @Property(tries = 300)
    void fuzzyLookupEqualsBruteForceDamerauSet(@ForAll @From("queries") String query) {
        List<Integer> expected = bruteForce(query);
        List<Integer> actual = INDEX.fuzzyTokenLookup(query);
        assertThat(actual).as("query '%s'", query).isEqualTo(expected);
    }

    /**
     * Brute force: every indexed token within the length-adaptive optimal-string-alignment
     * distance of the query, in token-id order.
     */
    private static List<Integer> bruteForce(String query) {
        String q = query.toLowerCase(Locale.ROOT);
        int budget = SymmetricDeleteFuzzy.maxDistanceForLength(q.length());
        List<Integer> result = new ArrayList<>();
        for (int tokenId = 0; tokenId < TOKENS.size(); tokenId++) {
            if (osaDistance(q, TOKENS.get(tokenId)) <= budget) {
                result.add(tokenId);
            }
        }
        return result;
    }

    /**
     * Independent optimal string alignment (Damerau-Levenshtein without overlapping edits)
     * implementation for the brute-force oracle.
     */
    private static int osaDistance(String a, String b) {
        int lenA = a.length();
        int lenB = b.length();
        int[][] dp = new int[lenA + 1][lenB + 1];
        for (int i = 0; i <= lenA; i++) {
            dp[i][0] = i;
        }
        for (int j = 0; j <= lenB; j++) {
            dp[0][j] = j;
        }
        for (int i = 1; i <= lenA; i++) {
            for (int j = 1; j <= lenB; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                dp[i][j] = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2)
                        && a.charAt(i - 2) == b.charAt(j - 1)) {
                    dp[i][j] = Math.min(dp[i][j], dp[i - 2][j - 2] + 1);
                }
            }
        }
        return dp[lenA][lenB];
    }
}
