package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.index.SymmetricDeleteFuzzy;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import com.thanhdatpb.listingguard.trademark.match.PhraseMatcher;
import com.thanhdatpb.listingguard.trademark.match.Similarity;
import com.thanhdatpb.listingguard.trademark.match.SoundAlikeMatcher;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Mark-side similarity before goods relatedness is multiplied in. */
public record MatchScore(double markSimilarity, MatchType matchType, String reason) {

    public static final double EXACT = 1.0;
    public static final double PLURAL = 0.95;
    public static final double SOUND_ALIKE = 0.90;
    public static final double WORD_ORDER_VARIANT = PhraseMatcher.WORD_ORDER_VARIANT_CONFIDENCE;

    public MatchScore {
        if (markSimilarity < 0.0 || markSimilarity > 1.0) {
            throw new IllegalArgumentException("mark similarity must be between 0 and 1");
        }
        if (matchType == null || reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("match type and reason are required");
        }
    }

    public double total(double goodsRelatedness) {
        if (goodsRelatedness < 0.0 || goodsRelatedness > 1.0) {
            throw new IllegalArgumentException("goods relatedness must be between 0 and 1");
        }
        return markSimilarity * goodsRelatedness;
    }

    /** Compares one normalized listing token with one normalized mark token. */
    public static Optional<MatchScore> compareToken(String listingToken, String markToken,
                                                    SoundAlikeMatcher soundAlike) {
        if (listingToken == null || markToken == null || listingToken.isBlank() || markToken.isBlank()) {
            return Optional.empty();
        }
        if (listingToken.equals(markToken)) {
            return Optional.of(new MatchScore(EXACT, MatchType.EXACT, "exact"));
        }
        if (sameSingular(listingToken, markToken)) {
            return Optional.of(new MatchScore(PLURAL, MatchType.PLURAL, "plural"));
        }
        if (soundAlike != null && soundAlike.isSoundAlike(listingToken, markToken)) {
            return Optional.of(new MatchScore(SOUND_ALIKE, MatchType.SOUND_ALIKE, "sound-alike"));
        }
        CommonWordFilter commonWords = soundAlike == null ? null : CommonWordFilter.shipped();
        if (commonWords != null && commonWords.isCommonWord(listingToken)) {
            return Optional.empty();
        }
        int maxDistance = SymmetricDeleteFuzzy.maxDistanceForLength(listingToken.length());
        if (Similarity.osaDistance(listingToken, markToken) > maxDistance) {
            return Optional.empty();
        }
        double similarity = Similarity.score(listingToken, markToken);
        return similarity >= 1.0 ? Optional.of(new MatchScore(EXACT, MatchType.EXACT, "exact"))
                : Optional.of(new MatchScore(similarity, MatchType.FUZZY, "fuzzy"));
    }

    /**
     * Compares a whole normalized listing token sequence with a mark. Multi-word marks are
     * accepted only through {@link PhraseMatcher}; a lone token can never match a phrase.
     */
    public static Optional<MatchScore> comparePhrase(List<String> listingTokens, List<String> markTokens,
                                                     Set<Integer> disclaimedIndexes,
                                                     SoundAlikeMatcher soundAlike) {
        if (listingTokens == null || markTokens == null || markTokens.isEmpty()) {
            return Optional.empty();
        }
        List<String> listing = List.copyOf(listingTokens);
        List<String> mark = List.copyOf(markTokens);
        if (mark.size() == 1) {
            return bestTokenScore(listing, mark.get(0), soundAlike);
        }
        PhraseMatcher.MarkPhrase phrase = new PhraseMatcher.MarkPhrase(mark,
                disclaimedIndexes == null ? Set.of() : disclaimedIndexes);
        return PhraseMatcher.find(listing, phrase).map(match -> {
            if (match.type() == PhraseMatcher.Type.WHOLE_PHRASE) {
                return new MatchScore(EXACT, MatchType.PHRASE, "exact-phrase");
            }
            return new MatchScore(WORD_ORDER_VARIANT, MatchType.WORD_ORDER_VARIANT, "word-order-variant");
        });
    }

    private static Optional<MatchScore> bestTokenScore(List<String> listingTokens, String markToken,
                                                       SoundAlikeMatcher soundAlike) {
        MatchScore best = null;
        for (String listingToken : listingTokens) {
            Optional<MatchScore> current = compareToken(listingToken, markToken, soundAlike);
            if (current.isPresent() && (best == null || current.get().markSimilarity() > best.markSimilarity())) {
                best = current.get();
            }
        }
        return Optional.ofNullable(best);
    }

    private static boolean sameSingular(String a, String b) {
        return singularCandidates(a).contains(b) || singularCandidates(b).contains(a);
    }

    private static List<String> singularCandidates(String token) {
        if (token.endsWith("ies") && token.length() >= 4) {
            return List.of(token.substring(0, token.length() - 3) + "y");
        }
        if (token.endsWith("es") && token.length() >= 3) {
            String base = token.substring(0, token.length() - 2);
            String withoutS = token.substring(0, token.length() - 1);
            return List.of(base, withoutS);
        }
        if (token.endsWith("s") && token.length() >= 2) {
            return List.of(token.substring(0, token.length() - 1));
        }
        return Collections.emptyList();
    }
}
