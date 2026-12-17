package com.thanhdatpb.listingguard.trademark.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

/**
 * Seeded property tests for {@link EnhancedNormalizer} (ADR-095, Step 2).
 * Tests cover:
 * - Idempotence of normalization
 * - Repeat-collapse behavior
 * - Space-free key generation
 * - TR39 skeleton properties
 */
class EnhancedNormalizerPropertiesTest {

    private static final int DEFAULT_TRIES = 1_000;
    private static final long SEED = 20261215L;
    private static final List<String[]> CONFUSABLE_PAIRS = List.of(
            new String[]{"paypal", "paypa1"},
            new String[]{"google", "googl3"},
            new String[]{"facebook", "faceb00k"},
            new String[]{"microsoft", "micr0s0ft"},
            new String[]{"amazon", "amaz0n"});
    private static final List<String[]> NON_CONFUSABLE_PAIRS = List.of(
            new String[]{"apple", "orange"},
            new String[]{"google", "yahoo"},
            new String[]{"paypal", "stripe"},
            new String[]{"microsoft", "apple"},
            new String[]{"amazon", "ebay"},
            new String[]{"netflix", "hulu"},
            new String[]{"twitter", "facebook"},
            new String[]{"instagram", "twitter"},
            new String[]{"linkedin", "github"},
            new String[]{"youtube", "vimeo"});

    @RepeatedTest(DEFAULT_TRIES)
    void normalize_is_idempotent_ascii(RepetitionInfo repetitionInfo) {
        String text = asciiString(random(repetitionInfo, 1));
        String normalized = EnhancedNormalizer.normalize(text);
        assertThat(EnhancedNormalizer.normalize(normalized)).isEqualTo(normalized);
    }

    @RepeatedTest(DEFAULT_TRIES)
    void fuzzyNormalize_is_idempotent_ascii(RepetitionInfo repetitionInfo) {
        String text = asciiString(random(repetitionInfo, 2));
        String normalized = EnhancedNormalizer.fuzzyNormalize(text);
        assertThat(EnhancedNormalizer.fuzzyNormalize(normalized)).isEqualTo(normalized);
    }

    @RepeatedTest(DEFAULT_TRIES)
    void skeleton_is_idempotent_ascii(RepetitionInfo repetitionInfo) {
        String text = asciiString(random(repetitionInfo, 3));
        String skeleton = EnhancedNormalizer.skeleton(text);
        assertThat(EnhancedNormalizer.skeleton(skeleton)).isEqualTo(skeleton);
    }

    @RepeatedTest(DEFAULT_TRIES)
    void collapseRepeats_never_increases_length(RepetitionInfo repetitionInfo) {
        String text = arbitraryUnicodeString(random(repetitionInfo, 4));
        String collapsed = EnhancedNormalizer.collapseRepeats(text);
        assertThat(collapsed.length()).isLessThanOrEqualTo(text.length());
    }

    @RepeatedTest(DEFAULT_TRIES)
    void collapseRepeats_eliminates_consecutive_duplicates(RepetitionInfo repetitionInfo) {
        String text = arbitraryUnicodeString(random(repetitionInfo, 5));
        String collapsed = EnhancedNormalizer.collapseRepeats(text);
        for (int i = 0; i < collapsed.length() - 1; ) {
            int cp1 = collapsed.codePointAt(i);
            i += Character.charCount(cp1);
            int cp2 = collapsed.codePointAt(i);
            assertThat(cp1).isNotEqualTo(cp2);
        }
    }

    @RepeatedTest(DEFAULT_TRIES)
    void removeSpaces_never_increases_length(RepetitionInfo repetitionInfo) {
        String text = arbitraryUnicodeString(random(repetitionInfo, 6));
        String noSpaces = EnhancedNormalizer.removeSpaces(text);
        assertThat(noSpaces.length()).isLessThanOrEqualTo(text.length());
    }

    @RepeatedTest(DEFAULT_TRIES)
    void removeSpaces_removes_all_whitespace(RepetitionInfo repetitionInfo) {
        String text = arbitraryUnicodeString(random(repetitionInfo, 7));
        String noSpaces = EnhancedNormalizer.removeSpaces(text);
        assertThat(noSpaces).doesNotContain(" ");
        assertThat(noSpaces).doesNotContain("\t");
        assertThat(noSpaces).doesNotContain("\n");
        assertThat(noSpaces).doesNotContain("\r");
    }

    @RepeatedTest(DEFAULT_TRIES)
    void removeSpaces_preserves_non_whitespace_order(RepetitionInfo repetitionInfo) {
        String text = arbitraryUnicodeString(random(repetitionInfo, 8));
        String noSpaces = EnhancedNormalizer.removeSpaces(text);
        String expected = text.replaceAll("\\s+", "");
        assertThat(noSpaces).isEqualTo(expected);
    }

    @RepeatedTest(DEFAULT_TRIES)
    void fuzzyNormalize_contains_no_spaces(RepetitionInfo repetitionInfo) {
        String text = asciiString(random(repetitionInfo, 9));
        String normalized = EnhancedNormalizer.fuzzyNormalize(text);
        assertThat(normalized).doesNotContain(" ");
    }

    @RepeatedTest(DEFAULT_TRIES)
    void fuzzyNormalize_all_lowercase(RepetitionInfo repetitionInfo) {
        String text = asciiString(random(repetitionInfo, 10));
        String normalized = EnhancedNormalizer.fuzzyNormalize(text);
        assertThat(normalized).isEqualTo(normalized.toLowerCase(Locale.ROOT));
    }

    @RepeatedTest(DEFAULT_TRIES)
    void skeleton_confusable_chars_equal(RepetitionInfo repetitionInfo) {
        String[] pair = CONFUSABLE_PAIRS.get(random(repetitionInfo, 11).nextInt(CONFUSABLE_PAIRS.size()));
        String a = pair[0];
        String b = pair[1];
        assertThat(EnhancedNormalizer.areConfusable(a, b)).isTrue();
    }

    @RepeatedTest(DEFAULT_TRIES)
    void skeleton_non_confusable_chars_not_equal(RepetitionInfo repetitionInfo) {
        String[] pair = NON_CONFUSABLE_PAIRS.get(random(repetitionInfo, 12).nextInt(NON_CONFUSABLE_PAIRS.size()));
        String a = pair[0];
        String b = pair[1];
        assertThat(EnhancedNormalizer.areConfusable(a, b)).isFalse();
    }

    private static Random random(RepetitionInfo repetitionInfo, int property) {
        return new Random(SEED + property * 1_000_003L + repetitionInfo.getCurrentRepetition());
    }

    private static String asciiString(Random random) {
        int length = random.nextInt(51);
        StringBuilder text = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            text.append((char) random.nextInt(128));
        }
        return text.toString();
    }

    private static String arbitraryUnicodeString(Random random) {
        int length = random.nextInt(101);
        StringBuilder text = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            text.append((char) random.nextInt(Character.MAX_VALUE + 1));
        }
        return text.toString();
    }
}
