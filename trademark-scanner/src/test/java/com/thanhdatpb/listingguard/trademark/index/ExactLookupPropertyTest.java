package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.Arrays;
import java.util.Locale;

/**
 * Simple test for exact lookup property.
 */
class ExactLookupPropertyTest {

    @Test
    void exactLookupProperty() {
        List<String> tokens = List.of("apple", "google", "microsoft", "amazon", "facebook");
        FuzzyTrademarkIndex index = buildTestIndex(tokens);

        // Test exact lookup for "apple"
        int[] exactResult = index.exactLookup("apple");
        System.out.println("Exact lookup result for 'apple': " + Arrays.toString(exactResult));

        // Brute-force exact verification - find all recordIds for the matching token
        List<Integer> bruteForceResult = new ArrayList<>();
        String normalizedQuery = "apple".toLowerCase(Locale.ROOT);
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

        System.out.println("Exact lookup result for 'apple': " + Arrays.toString(exactResult));
        System.out.println("Brute force result: " + bruteForceResult);
        System.out.println("Index numTokens: " + index.numTokens());
        System.out.println("Token arena size: " + index.tokenArena().size());

        List<Integer> sortedIndex = new ArrayList<>();
        for (int id : exactResult) sortedIndex.add(id);
        List<Integer> sortedBrute = new ArrayList<>(bruteForceResult);
        Collections.sort(sortedIndex);
        Collections.sort(bruteForceResult);

        assertThat(sortedIndex).isEqualTo(bruteForceResult);
    }

    private FuzzyTrademarkIndex buildTestIndex(List<String> tokens) {
        String[] tokensArray = tokens.toArray(new String[0]);

        KeyArena.Builder arenaBuilder = new KeyArena.Builder();
        for (String token : tokensArray) {
            arenaBuilder.addKey(token);
        }
        KeyArena tokenArena = arenaBuilder.build();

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

        return new FuzzyTrademarkIndex(
            tokenArena, exactMap, exactPostings, null, 0, tokensArray.length, 1, 1);
    }
}
