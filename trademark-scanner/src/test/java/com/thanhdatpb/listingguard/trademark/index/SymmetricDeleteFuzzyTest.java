package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Unit tests for SymmetricDeleteFuzzy.
 */
class SymmetricDeleteFuzzyTest {

    @Test
    void maxDistanceForLength_exact_only_for_short() {
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(1)).isEqualTo(0);
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(2)).isEqualTo(0);
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(3)).isEqualTo(0);
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(4)).isEqualTo(0);
    }

    @Test
    void maxDistanceForLength_d1_for_medium() {
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(5)).isEqualTo(1);
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(6)).isEqualTo(1);
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(7)).isEqualTo(1);
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(8)).isEqualTo(1);
    }

    @Test
    void maxDistanceForLength_d2_for_long() {
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(9)).isEqualTo(2);
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(10)).isEqualTo(2);
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(20)).isEqualTo(2);
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(100)).isEqualTo(2);
    }

    @Test
    void generateDeletes_distance_1() {
        List<String> deletes = SymmetricDeleteFuzzy.generateDeletes("apple", 1);
        
        // Distance 1: remove one char at each position
        // "apple" -> remove index 0: "pple", index 1: "aple", index 2: "aple", index 3: "appe", index 4: "appl"
        // Note: removing first 'p' (idx 1) and second 'p' (idx 2) both give "aple"
        assertThat(deletes).hasSize(5);
        assertThat(deletes).containsExactlyInAnyOrder("pple", "aple", "aple", "appe", "appl");
    }

    @Test
    void generateDeletes_distance_2() {
        List<String> deletes = SymmetricDeleteFuzzy.generateDeletes("abc", 2);
        
        // Distance 1: "bc", "ac", "ab" (3)
        // Distance 2: "c", "b", "a" (3)
        assertThat(deletes).hasSize(6);
        assertThat(deletes).contains("bc", "ac", "ab", "c", "b", "a");
    }

    @Test
    void generateDeletes_empty_string() {
        assertThat(SymmetricDeleteFuzzy.generateDeletes("", 1)).isEmpty();
        assertThat(SymmetricDeleteFuzzy.generateDeletes("", 2)).isEmpty();
    }

    @Test
    void generateDeletes_single_char() {
        assertThat(SymmetricDeleteFuzzy.generateDeletes("a", 1)).isEmpty();
        assertThat(SymmetricDeleteFuzzy.generateDeletes("a", 2)).isEmpty();
    }

    @Test
    void generateDeletes_maxDist_0() {
        assertThat(SymmetricDeleteFuzzy.generateDeletes("apple", 0)).isEmpty();
    }

    @Test
    void withinDistance_exact_match() {
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "apple", 0)).isTrue();
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "apple", 1)).isTrue();
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "apple", 2)).isTrue();
    }

    @Test
    void withinDistance_substitution() {
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "applx", 1)).isTrue();
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "applx", 0)).isFalse();
    }

    @Test
    void withinDistance_insertion() {
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "applex", 1)).isTrue();
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "applex", 0)).isFalse();
    }

    @Test
    void withinDistance_deletion() {
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "appl", 1)).isTrue();
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "appl", 0)).isFalse();
    }

    @Test
    void withinDistance_transposition() {
        // Transposition: "apple" -> "aplpe" (swap p and l)
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "aplpe", 1)).isTrue();
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "aplpe", 0)).isFalse();
    }

    @Test
    void withinDistance_length_difference_exceeds_max() {
        assertThat(SymmetricDeleteFuzzy.withinDistance("a", "abcde", 2)).isFalse(); // diff 4 > 2
        assertThat(SymmetricDeleteFuzzy.withinDistance("a", "abcde", 4)).isTrue(); // diff 4 <= 4
    }

    @Test
    void withinDistance_null_inputs() {
        assertThat(SymmetricDeleteFuzzy.withinDistance(null, "apple", 1)).isFalse();
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", null, 1)).isFalse();
        assertThat(SymmetricDeleteFuzzy.withinDistance(null, null, 1)).isFalse();
    }

    @Test
    void hash64_consistency() {
        long h1 = SymmetricDeleteFuzzy.hash64("test");
        long h2 = SymmetricDeleteFuzzy.hash64("test");
        assertThat(h1).isEqualTo(h2);
    }

    @Test
    void hash64_different_inputs() {
        long h1 = SymmetricDeleteFuzzy.hash64("apple");
        long h2 = SymmetricDeleteFuzzy.hash64("google");
        assertThat(h1).isNotEqualTo(h2);
    }

    @Test
    void generateDeletes_maxDist_1() {
        List<String> deletes = SymmetricDeleteFuzzy.generateDeletes("abcde", 1);
        assertThat(deletes).hasSize(5); // 5 positions to delete
    }

    @Test
    void generateDeletes_maxDist_2() {
        List<String> deletes = SymmetricDeleteFuzzy.generateDeletes("abcde", 2);
        // d=1: 5 deletes, d=2: C(5,2)=10 deletes = 15 total
        assertThat(deletes).hasSize(15);
    }

    @Test
    void withinDistance_case_insensitive() {
        assertThat(SymmetricDeleteFuzzy.withinDistance("Apple", "apple", 0)).isTrue();
        assertThat(SymmetricDeleteFuzzy.withinDistance("APPLE", "apple", 0)).isTrue();
    }
}
