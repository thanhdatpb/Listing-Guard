package com.thanhdatpb.listingguard.trademark.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.List;

/**
 * jqwik property-based tests for {@link EnhancedNormalizer} (ADR-095, Step 2).
 * Tests cover:
 * - Idempotence of normalization
 * - Repeat-collapse behavior
 * - Space-free key generation
 * - TR39 skeleton properties
 */
class EnhancedNormalizerProperties {

    // ------------------------------------------------------------------------
    // Idempotence (ASCII only for stability)
    // ------------------------------------------------------------------------

    @Property
    void normalize_is_idempotent_ascii(@ForAll("asciiStrings") String text) {
        String normalized = EnhancedNormalizer.normalize(text);
        assertThat(EnhancedNormalizer.normalize(normalized)).isEqualTo(normalized);
    }

    @Property
    void fuzzyNormalize_is_idempotent_ascii(@ForAll("asciiStrings") String text) {
        String normalized = EnhancedNormalizer.fuzzyNormalize(text);
        assertThat(EnhancedNormalizer.fuzzyNormalize(normalized)).isEqualTo(normalized);
    }

    @Property
    void skeleton_is_idempotent_ascii(@ForAll("asciiStrings") String text) {
        String skeleton = EnhancedNormalizer.skeleton(text);
        assertThat(EnhancedNormalizer.skeleton(skeleton)).isEqualTo(skeleton);
    }

    // ------------------------------------------------------------------------
    // Repeat-collapse properties
    // ------------------------------------------------------------------------

    @Property
    void collapseRepeats_never_increases_length(@ForAll String text) {
        String collapsed = EnhancedNormalizer.collapseRepeats(text);
        assertThat(collapsed.length()).isLessThanOrEqualTo(text.length());
    }

    @Property
    void collapseRepeats_eliminates_consecutive_duplicates(@ForAll String text) {
        String collapsed = EnhancedNormalizer.collapseRepeats(text);
        // Check no consecutive duplicate code points
        for (int i = 0; i < collapsed.length() - 1; ) {
            int cp1 = collapsed.codePointAt(i);
            i += Character.charCount(cp1);
            int cp2 = collapsed.codePointAt(i);
            assertThat(cp1).isNotEqualTo(cp2);
        }
    }

    // ------------------------------------------------------------------------
    // Space-free key properties
    // ------------------------------------------------------------------------

    @Property
    void removeSpaces_never_increases_length(@ForAll String text) {
        String noSpaces = EnhancedNormalizer.removeSpaces(text);
        assertThat(noSpaces.length()).isLessThanOrEqualTo(text.length());
    }

    @Property
    void removeSpaces_removes_all_whitespace(@ForAll String text) {
        String noSpaces = EnhancedNormalizer.removeSpaces(text);
        assertThat(noSpaces).doesNotContain(" ");
        assertThat(noSpaces).doesNotContain("\t");
        assertThat(noSpaces).doesNotContain("\n");
        assertThat(noSpaces).doesNotContain("\r");
    }

    @Property
    void removeSpaces_preserves_non_whitespace_order(@ForAll String text) {
        String noSpaces = EnhancedNormalizer.removeSpaces(text);
        String expected = text.replaceAll("\\s+", "");
        assertThat(noSpaces).isEqualTo(expected);
    }

    // ------------------------------------------------------------------------
    // Full fuzzy normalize properties (ASCII)
    // ------------------------------------------------------------------------

    @Property
    void fuzzyNormalize_contains_no_spaces(@ForAll("asciiStrings") String text) {
        String normalized = EnhancedNormalizer.fuzzyNormalize(text);
        assertThat(normalized).doesNotContain(" ");
    }

    @Property
    void fuzzyNormalize_all_lowercase(@ForAll("asciiStrings") String text) {
        String normalized = EnhancedNormalizer.fuzzyNormalize(text);
        assertThat(normalized).isEqualTo(normalized.toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------------
    // TR39 skeleton properties
    // ------------------------------------------------------------------------

    @Property
    void skeleton_confusable_chars_equal(@ForAll("confusablePairs") String[] pair) {
        String a = pair[0];
        String b = pair[1];
        assertThat(EnhancedNormalizer.areConfusable(a, b)).isTrue();
    }

    @Property
    void skeleton_non_confusable_chars_not_equal(@ForAll("nonConfusablePairs") String[] pair) {
        String a = pair[0];
        String b = pair[1];
        assertThat(EnhancedNormalizer.areConfusable(a, b)).isFalse();
    }

    // ------------------------------------------------------------------------
    // Providers
    // ------------------------------------------------------------------------

    @Provide
    static net.jqwik.api.Arbitrary<String> asciiStrings() {
        return net.jqwik.api.Arbitraries.strings()
                .ofMinLength(0).ofMaxLength(50)
                .filter(s -> s.chars().allMatch(c -> c <= 127));
    }

    @Provide
    static net.jqwik.api.Arbitrary<String[]> confusablePairs() {
        return net.jqwik.api.Arbitraries.of(
                new String[]{"paypal", "paypa1"},
                new String[]{"google", "googl3"},
                new String[]{"facebook", "faceb00k"},
                new String[]{"microsoft", "micr0s0ft"},
                new String[]{"amazon", "amaz0n"}
        );
    }

    @Provide
    static net.jqwik.api.Arbitrary<String[]> nonConfusablePairs() {
        return net.jqwik.api.Arbitraries.of(
                new String[]{"apple", "orange"},
                new String[]{"google", "yahoo"},
                new String[]{"paypal", "stripe"},
                new String[]{"microsoft", "apple"},
                new String[]{"amazon", "ebay"},
                new String[]{"netflix", "hulu"},
                new String[]{"twitter", "facebook"},
                new String[]{"instagram", "twitter"},
                new String[]{"linkedin", "github"},
                new String[]{"youtube", "vimeo"}
        );
    }
}
