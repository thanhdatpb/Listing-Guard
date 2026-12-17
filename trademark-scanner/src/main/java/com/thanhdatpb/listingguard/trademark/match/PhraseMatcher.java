package com.thanhdatpb.listingguard.trademark.match;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * The match unit of a mark (weak-mark-rules.v1.md W1/W4, ADR-095 Step 4).
 *
 * <ul>
 *   <li>A multi-word mark matches only when its whole phrase appears in consecutive listing tokens. A
 *       listing word "love" never matches the mark "LOVE YOUR MOTHER EARTH"; an inserted word breaks the
 *       phrase.</li>
 *   <li>The same tokens in another order are a {@link Type#WORD_ORDER_VARIANT}: a separate,
 *       lower-confidence match type, never promoted to a whole-phrase match.</li>
 *   <li>A token the mark disclaims (the D0/D1 part) never counts by itself; a mark whose tokens are all
 *       disclaimed never matches. A whole phrase that contains a non-disclaimed token still counts.</li>
 * </ul>
 *
 * <p>Tokens are the normalized tokens of {@code TextNormalizer}, lower-case and one space apart; this
 * class does no normalization of its own.
 */
public final class PhraseMatcher {

    /** Confidence of a whole-phrase match. */
    public static final double WHOLE_PHRASE_CONFIDENCE = 1.0;
    /** Confidence of the same tokens in another order: lower, and a different type. */
    public static final double WORD_ORDER_VARIANT_CONFIDENCE = 0.6;

    public enum Type {
        WHOLE_PHRASE,
        WORD_ORDER_VARIANT
    }

    /**
     * A mark in match form and the indexes of its disclaimed tokens.
     */
    public record MarkPhrase(List<String> tokens, Set<Integer> disclaimedIndexes) {

        public MarkPhrase {
            tokens = List.copyOf(tokens);
            disclaimedIndexes = Set.copyOf(disclaimedIndexes);
            for (int index : disclaimedIndexes) {
                if (index < 0 || index >= tokens.size()) {
                    throw new IllegalArgumentException("disclaimed index " + index + " is outside " + tokens);
                }
            }
        }

        public static MarkPhrase of(String... tokens) {
            return new MarkPhrase(List.of(tokens), Set.of());
        }

        /** The same phrase with the given token positions marked as disclaimed. */
        public MarkPhrase disclaim(int... indexes) {
            Set<Integer> disclaimed = new HashSet<>(disclaimedIndexes);
            for (int index : indexes) {
                disclaimed.add(index);
            }
            return new MarkPhrase(tokens, disclaimed);
        }

        public boolean isDisclaimed(int index) {
            return disclaimedIndexes.contains(index);
        }

        public boolean allDisclaimed() {
            return !tokens.isEmpty() && disclaimedIndexes.size() == tokens.size();
        }
    }

    /** A match span: {@code start} inclusive, {@code endExclusive} exclusive. */
    public record Match(Type type, int start, int endExclusive, double confidence) {
        public int length() {
            return endExclusive - start;
        }
    }

    private PhraseMatcher() {
    }

    /**
     * The first whole-phrase match in {@code listing}, or else the first word-order variant. Empty when
     * the phrase does not appear and no adjacent window holds the same tokens.
     */
    public static Optional<Match> find(List<String> listing, MarkPhrase mark) {
        if (listing == null || mark.tokens().isEmpty() || mark.allDisclaimed()) {
            return Optional.empty();
        }
        List<String> tokens = mark.tokens();
        int width = tokens.size();
        if (listing.size() < width) {
            return Optional.empty();
        }
        int whole = Collections.indexOfSubList(listing, tokens);
        if (whole >= 0) {
            return Optional.of(new Match(Type.WHOLE_PHRASE, whole, whole + width, WHOLE_PHRASE_CONFIDENCE));
        }
        List<String> sortedMark = sorted(tokens);
        for (int start = 0; start + width <= listing.size(); start++) {
            List<String> window = listing.subList(start, start + width);
            if (!window.equals(tokens) && sorted(window).equals(sortedMark)) {
                return Optional.of(new Match(Type.WORD_ORDER_VARIANT, start, start + width,
                        WORD_ORDER_VARIANT_CONFIDENCE));
            }
        }
        return Optional.empty();
    }

    /**
     * Every window of {@code listing} in which each mark token, in order, is accepted by {@code sameToken}
     * (listing token first, mark token second). The whole phrase is still required: a window has exactly as
     * many tokens as the mark, and one rejected token rejects the window. A disclaimed token is never
     * compared with tolerance; it must appear as written. Word order is not relaxed here.
     */
    public static List<Match> findWhole(List<String> listing, MarkPhrase mark, BiPredicate<String, String> sameToken) {
        if (listing == null || mark.tokens().isEmpty() || mark.allDisclaimed()) {
            return List.of();
        }
        List<String> tokens = mark.tokens();
        int width = tokens.size();
        List<Match> matches = new ArrayList<>();
        for (int start = 0; start + width <= listing.size(); start++) {
            boolean all = true;
            for (int i = 0; i < width && all; i++) {
                String written = listing.get(start + i);
                String expected = tokens.get(i);
                all = written.equals(expected) || (!mark.isDisclaimed(i) && sameToken.test(written, expected));
            }
            if (all) {
                matches.add(new Match(Type.WHOLE_PHRASE, start, start + width, WHOLE_PHRASE_CONFIDENCE));
            }
        }
        return List.copyOf(matches);
    }

    private static List<String> sorted(List<String> tokens) {
        List<String> copy = new ArrayList<>(tokens);
        Collections.sort(copy);
        return copy;
    }
}
