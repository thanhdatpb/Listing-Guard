package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Unit tests for SymmetricDeleteFuzzy.
 */
class SymmetricDeleteFuzzyTest {

    private static KeyArena arenaOf(String... keys) {
        KeyArena.Builder builder = new KeyArena.Builder();
        for (String key : keys) {
            builder.addKey(key);
        }
        return builder.build();
    }

    @Test
    void maxDistanceForLength_exact_only_for_short() {
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(1)).isZero();
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(2)).isZero();
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(3)).isZero();
        assertThat(SymmetricDeleteFuzzy.maxDistanceForLength(4)).isZero();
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
        assertThat(deletes).hasSize(5);
        assertThat(deletes).containsExactlyInAnyOrder("pple", "aple", "aple", "appe", "appl");
    }

    @Test
    void generateDeletes_distance_2() {
        List<String> deletes = SymmetricDeleteFuzzy.generateDeletes("abc", 2);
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
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "aplpe", 1)).isTrue();
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", "aplpe", 0)).isFalse();
    }

    @Test
    void withinDistance_length_difference_exceeds_max() {
        assertThat(SymmetricDeleteFuzzy.withinDistance("a", "abcde", 2)).isFalse();
        assertThat(SymmetricDeleteFuzzy.withinDistance("a", "abcde", 4)).isTrue();
    }

    @Test
    void withinDistance_null_inputs() {
        assertThat(SymmetricDeleteFuzzy.withinDistance(null, "apple", 1)).isFalse();
        assertThat(SymmetricDeleteFuzzy.withinDistance("apple", null, 1)).isFalse();
        assertThat(SymmetricDeleteFuzzy.withinDistance(null, null, 1)).isFalse();
    }

    @Test
    void withinDistance_case_insensitive() {
        assertThat(SymmetricDeleteFuzzy.withinDistance("Apple", "apple", 0)).isTrue();
        assertThat(SymmetricDeleteFuzzy.withinDistance("APPLE", "apple", 0)).isTrue();
    }

    @Test
    void hash64_consistency() {
        assertThat(SymmetricDeleteFuzzy.hash64("test")).isEqualTo(SymmetricDeleteFuzzy.hash64("test"));
        assertThat(SymmetricDeleteFuzzy.hash64("apple")).isNotEqualTo(SymmetricDeleteFuzzy.hash64("google"));
    }

    @Test
    void build_and_fuzzyLookup_finds_d1_token() {
        KeyArena arena = arenaOf("tundra", "amazon", "warrior");
        SymmetricDeleteFuzzy fuzzy = SymmetricDeleteFuzzy.build(arena, 3);

        // "tuntra" (6 letters -> d=1) must find "tundra"
        assertThat(fuzzy.fuzzyLookup("tuntra")).containsExactly(0);
        assertThat(fuzzy.fuzzyLookup("TUNTRA")).containsExactly(0);
    }

    @Test
    void build_and_fuzzyLookup_finds_d2_token() {
        KeyArena arena = arenaOf("poloberry", "google");
        SymmetricDeleteFuzzy fuzzy = SymmetricDeleteFuzzy.build(arena, 2);

        // "pollobery" vs "poloberry": one extra letter, within d=2 for a 9-letter query
        assertThat(fuzzy.fuzzyLookup("pollobery")).containsExactly(0);
    }

    @Test
    void fuzzyLookup_short_query_is_exact_only() {
        KeyArena arena = arenaOf("nike", "mike");
        SymmetricDeleteFuzzy fuzzy = SymmetricDeleteFuzzy.build(arena, 2);

        // 4-letter queries have no edit budget: exact only
        assertThat(fuzzy.fuzzyLookup("nike")).containsExactly(0);
        assertThat(fuzzy.fuzzyLookup("mike")).containsExactly(1);
        assertThat(fuzzy.fuzzyLookup("bike")).isEmpty();
    }

    @Test
    void fuzzyLookup_verifies_and_rejects_far_candidates() {
        // "kbestrl" and "kestral" share the d1 delete "kestrl", but their own distance is 2:
        // the candidate is found by the delete index and must then be rejected by the verification.
        KeyArena arena = arenaOf("kbestrl");
        SymmetricDeleteFuzzy fuzzy = SymmetricDeleteFuzzy.build(arena, 1);

        assertThat(fuzzy.fuzzyLookup("kestral")).isEmpty();
    }

    @Test
    void fuzzyLookup_finds_near_candidates_and_dedupes() {
        KeyArena arena = arenaOf("tundra", "tundras", "trauma");
        SymmetricDeleteFuzzy fuzzy = SymmetricDeleteFuzzy.build(arena, 3);

        // "tundraa" (7 -> d1): tundra is one insertion away, tundras one substitution away
        assertThat(fuzzy.fuzzyLookup("tundraa")).containsExactly(0, 1);
        // "tundrass" (8 -> d1): tundra is d2 (rejected), tundras is d1 (kept)
        assertThat(fuzzy.fuzzyLookup("tundrass")).containsExactly(1);
        // "tundraxz" (8 -> d1): no candidate is within budget
        assertThat(fuzzy.fuzzyLookup("tundraxz")).isEmpty();
    }

    @Test
    void fuzzyLookup_null_and_empty() {
        KeyArena arena = arenaOf("tundra");
        SymmetricDeleteFuzzy fuzzy = SymmetricDeleteFuzzy.build(arena, 1);

        assertThat(fuzzy.fuzzyLookup(null)).isEmpty();
        assertThat(fuzzy.fuzzyLookup("")).isEmpty();
    }

    @Test
    void build_distinguishes_phrase_keys_from_tokens() {
        KeyArena arena = arenaOf("kestrel", "air", "kestrel air");
        // only the first two keys are fuzzy-indexed tokens
        SymmetricDeleteFuzzy fuzzy = SymmetricDeleteFuzzy.build(arena, 2);

        assertThat(fuzzy.fuzzyLookup("kestrel")).containsExactly(0);
        assertThat(fuzzy.fuzzyLookup("keestrel")).containsExactly(0);
        assertThat(fuzzy.fuzzyLookup("kestrel air")).isEmpty(); // phrase key is not fuzzy-indexed
    }

    @Test
    void serialization_roundtrip_keeps_lookups() throws IOException {
        KeyArena arena = arenaOf("tundra", "poloberry", "nike", "kestrel air");
        SymmetricDeleteFuzzy original = SymmetricDeleteFuzzy.build(arena, 3);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            original.writeTo(out);
        }

        SymmetricDeleteFuzzy read;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            read = SymmetricDeleteFuzzy.readFrom(in, arena);
        }

        assertThat(read.numRows()).isEqualTo(original.numRows());
        assertThat(read.totalDeletePostings()).isEqualTo(original.totalDeletePostings());
        assertThat(read.fuzzyLookup("tuntra")).containsExactly(0);
        assertThat(read.fuzzyLookup("pollobery")).containsExactly(1);
        assertThat(read.fuzzyLookup("nike")).containsExactly(2);
        assertThat(read.fuzzyLookup("bike")).isEmpty();
    }

    @Test
    void empty_index() {
        KeyArena arena = arenaOf();
        SymmetricDeleteFuzzy fuzzy = SymmetricDeleteFuzzy.build(arena, 0);

        assertThat(fuzzy.numRows()).isZero();
        assertThat(fuzzy.totalDeletePostings()).isZero();
        assertThat(fuzzy.fuzzyLookup("anything")).isEmpty();
    }
}
