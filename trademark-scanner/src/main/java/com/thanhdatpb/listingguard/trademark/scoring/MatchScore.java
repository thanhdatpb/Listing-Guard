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
        return locatePhrase(listing, mark, disclaimedIndexes, soundAlike).map(Located::score);
    }

    /** A phrase score together with the listing tokens it covers. */
    record Located(MatchScore score, int start, int endExclusive) {
    }

    /**
     * The best match of a multi-word mark, in this order: the whole phrase as written; the whole phrase
     * with each token accepted by {@link #compareToken} (typo, plural, sound-alike); the same words in
     * another order. A window whose letters equal the mark's letters with the spaces elsewhere
     * ("zorvexmaison") is a whole phrase too.
     */
    static Optional<Located> locatePhrase(List<String> listing, List<String> mark, Set<Integer> disclaimedIndexes,
                                          SoundAlikeMatcher soundAlike) {
        PhraseMatcher.MarkPhrase phrase = new PhraseMatcher.MarkPhrase(mark,
                disclaimedIndexes == null ? Set.of() : disclaimedIndexes);
        Optional<PhraseMatcher.Match> written = PhraseMatcher.find(listing, phrase);
        if (written.isPresent() && written.get().type() == PhraseMatcher.Type.WHOLE_PHRASE) {
            return Optional.of(located(new MatchScore(EXACT, MatchType.PHRASE, "exact-phrase"), written.get()));
        }
        if (phrase.allDisclaimed()) {
            return Optional.empty();
        }
        Optional<Located> spaceFree = locateSpaceFree(listing, mark);
        if (spaceFree.isPresent()) {
            return spaceFree;
        }
        Located best = null;
        for (PhraseMatcher.Match window : PhraseMatcher.findWhole(listing, phrase,
                (token, markToken) -> compareToken(token, markToken, soundAlike).isPresent())) {
            MatchScore score = tolerantScore(listing.subList(window.start(), window.endExclusive()), mark, soundAlike);
            if (best == null || score.markSimilarity() > best.score().markSimilarity()) {
                best = located(score, window);
            }
        }
        if (best != null && (written.isEmpty() || best.score().markSimilarity() >= WORD_ORDER_VARIANT)) {
            return Optional.of(best);
        }
        return written.map(match -> located(
                new MatchScore(WORD_ORDER_VARIANT, MatchType.WORD_ORDER_VARIANT, "word-order-variant"), match));
    }

    private static Located located(MatchScore score, PhraseMatcher.Match match) {
        return new Located(score, match.start(), match.endExclusive());
    }

    private static Optional<Located> locateSpaceFree(List<String> listing, List<String> mark) {
        String target = String.join("", mark);
        for (int start = 0; start < listing.size(); start++) {
            StringBuilder joined = new StringBuilder();
            for (int end = start; end < listing.size() && joined.length() < target.length(); end++) {
                joined.append(listing.get(end));
                if (target.contentEquals(joined)) {
                    return Optional.of(new Located(new MatchScore(EXACT, MatchType.PHRASE, "space-free-phrase"),
                            start, end + 1));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Scores a window every token of which already matched. A sound-alike token gives the sound-alike
     * score; otherwise a typo is measured against the length of the whole phrase, so one wrong letter in
     * a long phrase costs less than one wrong letter in a short word.
     */
    private static MatchScore tolerantScore(List<String> window, List<String> mark, SoundAlikeMatcher soundAlike) {
        boolean sound = false;
        boolean fuzzy = false;
        for (int i = 0; i < mark.size(); i++) {
            if (window.get(i).equals(mark.get(i))) {
                continue;
            }
            MatchType type = compareToken(window.get(i), mark.get(i), soundAlike).orElseThrow().matchType();
            sound |= type == MatchType.SOUND_ALIKE;
            fuzzy |= type == MatchType.FUZZY;
        }
        double wholePhrase = Similarity.score(String.join(" ", window), String.join(" ", mark));
        if (fuzzy) {
            return new MatchScore(Math.min(PLURAL, wholePhrase), MatchType.FUZZY, "fuzzy-phrase");
        }
        if (sound) {
            return new MatchScore(SOUND_ALIKE, MatchType.SOUND_ALIKE, "sound-alike-phrase");
        }
        return new MatchScore(PLURAL, MatchType.PLURAL, "plural-phrase");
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
