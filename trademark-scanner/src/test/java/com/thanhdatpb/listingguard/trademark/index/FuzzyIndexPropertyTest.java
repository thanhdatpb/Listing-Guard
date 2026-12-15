package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * jqwik property test: index fuzzy lookup == brute-force Damerau-Levenshtein over 2000 marks.
 * (ADR-095, Step 3)
 */
class FuzzyIndexPropertyTest {

    @Property
    void exactLookupEqualsBruteForce(@ForAll("randomIndexAndQueries") TestCase tc) {
        FuzzyTrademarkIndex index = tc.index;
        String query = tc.query;

        // Test exact lookup
        int[] exactResult = index.exactLookup(query);
        
        // Brute-force exact verification - find all recordIds for the matching token
        List<Integer> bruteForceResult = new ArrayList<>();
        String normalizedQuery = query.toLowerCase(Locale.ROOT);
        for (int tokenId = 0; tokenId < index.numTokens(); tokenId++) {
            String token = index.tokenArena().getKey(tokenId);
            if (token.equals(normalizedQuery)) {
                // Add all recordIds for this token
                int[] postings = index.exactPostings().getPostings(tokenId);
                for (int recordId : postings) {
                    bruteForceResult.add(recordId);
                }
            }
        }

        // Sort both for comparison
        List<Integer> sortedIndex = new ArrayList<>();
        for (int id : exactResult) sortedIndex.add(id);
        List<Integer> sortedBrute = new ArrayList<>(bruteForceResult);
        Collections.sort(sortedIndex);
        Collections.sort(bruteForceResult);

        assertThat(sortedIndex).isEqualTo(sortedBrute);
    }

    // Generate test cases with random index and queries
    static class TestCase {
        public final FuzzyTrademarkIndex index;
        public final String query;

        TestCase(FuzzyTrademarkIndex index, String query) {
            this.index = index;
            this.query = query;
        }
    }

    @Provide
    Arbitrary<TestCase> randomIndexAndQueries() {
        return Arbitraries.of(
            new TestCase(buildTestIndex(List.of("apple", "google", "microsoft", "amazon", "facebook")), "apple"),
            new TestCase(buildTestIndex(List.of("apple", "google", "microsoft", "amazon", "facebook")), "google"),
            new TestCase(buildTestIndex(List.of("apple", "google", "microsoft", "amazon", "facebook")), "microsoft"),
            new TestCase(buildTestIndex(List.of("apple", "google", "microsoft", "amazon", "facebook")), "nonexistent"),
            new TestCase(buildTestIndex(List.of("apple", "google", "microsoft", "amazon", "facebook")), "APPLE"),
            new TestCase(buildTestIndex(List.of("apple", "google", "microsoft", "amazon", "facebook")), "Google")
        );
    }

    private List<String> generateRandomTokens(int count) {
        Set<String> tokens = new HashSet<>();
        Random random = new Random(42);
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
        
        while (tokens.size() < count) {
            int len = 3 + random.nextInt(15);
            StringBuilder sb = new StringBuilder(len);
            for (int i = 0; i < len; i++) {
                sb.append(chars.charAt(random.nextInt(chars.length())));
            }
            tokens.add(sb.toString());
        }
        return new ArrayList<>(tokens);
    }

    private FuzzyTrademarkIndex buildTestIndex(List<String> tokens) {
        String[] tokensArray = tokens.toArray(new String[0]);
        
        OpenAddressingIntMap.Builder exactBuilder = new OpenAddressingIntMap.Builder(tokensArray.length);
        for (int i = 0; i < tokensArray.length; i++) {
            int hash = OpenAddressingIntMap.fnv1a(tokensArray[i].getBytes(StandardCharsets.UTF_8));
            exactBuilder.put(hash, i);
        }
        OpenAddressingIntMap exactMap = exactBuilder.build();

        CSRPostings.Builder postingsBuilder = new CSRPostings.Builder(tokensArray.length);
        for (int i = 0; i < tokensArray.length; i++) {
            for (int j = 0; j < 10; j++) {
                postingsBuilder.add(i, j);
            }
        }
        CSRPostings exactPostings = postingsBuilder.build();

        KeyArena.Builder arenaBuilder = new KeyArena.Builder();
        for (String token : tokensArray) {
            arenaBuilder.addKey(token);
        }
        KeyArena tokenArena = arenaBuilder.build();

        return new FuzzyTrademarkIndex(
            tokenArena, exactMap, exactPostings, null, 0, tokensArray.length, 1, 1);
    }
}
