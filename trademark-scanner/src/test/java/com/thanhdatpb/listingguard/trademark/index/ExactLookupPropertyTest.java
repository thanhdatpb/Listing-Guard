package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.From;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Property test (ADR-095 Step 3): for a fixed random index and random queries,
 * {@link FuzzyTrademarkIndex#exactLookup(String)} returns exactly the records of every indexed key
 * that equals the query (ignoring case) - the brute-force exact set.
 */
class ExactLookupPropertyTest {

    private static final long SEED = 20261215L;
    private static final char[] ALPHABET = "aeioubcdfgklmnprstvxz".toCharArray();

    private static final FuzzyTrademarkIndex INDEX = buildIndex();
    private static final List<String> KEYS = allKeys(INDEX);
    private static final int NUM_RECORDS = 300;

    private static FuzzyTrademarkIndex buildIndex() {
        Random random = new Random(SEED);
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        for (int recordId = 0; recordId < NUM_RECORDS; recordId++) {
            if (recordId % 5 == 4) {
                builder.addMark(recordId, List.of(randomWord(random), randomWord(random)));
            } else {
                builder.addMark(recordId, List.of(randomWord(random)));
            }
        }
        return builder.build(1);
    }

    private static List<String> allKeys(FuzzyTrademarkIndex index) {
        List<String> keys = new ArrayList<>(index.numKeys());
        for (int keyId = 0; keyId < index.numKeys(); keyId++) {
            keys.add(index.keyArena().getKey(keyId));
        }
        return List.copyOf(keys);
    }

    private static String randomWord(Random random) {
        int len = 2 + random.nextInt(10);
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        return sb.toString();
    }

    @Provide
    Arbitrary<String> queries() {
        Arbitrary<String> indexed = Arbitraries.of(KEYS);
        Arbitrary<String> cased = Arbitraries.of(KEYS)
                .map(key -> key.toUpperCase(java.util.Locale.ROOT));
        Arbitrary<String> noise = Arbitraries.strings()
                .withChars(new String(ALPHABET))
                .ofMinLength(1)
                .ofMaxLength(14);
        return Arbitraries.oneOf(indexed, cased, noise);
    }

    @Property(tries = 300)
    void exactLookupEqualsBruteForceExactSet(@ForAll @From("queries") String query) {
        int[] expected = bruteForce(query);
        int[] actual = INDEX.exactLookup(query);
        assertThat(actual).as("query '%s'", query).containsExactly(expected);
    }

    private static int[] bruteForce(String query) {
        List<Integer> result = new ArrayList<>();
        String target = query.toLowerCase(java.util.Locale.ROOT);
        for (int keyId = 0; keyId < KEYS.size(); keyId++) {
            if (KEYS.get(keyId).equals(target)) {
                for (int recordId : INDEX.exactPostings().getPostings(keyId)) {
                    result.add(recordId);
                }
            }
        }
        return result.stream().mapToInt(Integer::intValue).sorted().distinct().toArray();
    }
}
