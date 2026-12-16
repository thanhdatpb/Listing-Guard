package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.index.FuzzyTrademarkIndex;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import com.thanhdatpb.listingguard.trademark.match.PhraseMatcher;
import com.thanhdatpb.listingguard.trademark.match.SoundAlikeMatcher;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Step-5 candidate verifier. Retrieval is exclusively delegated to {@link FuzzyTrademarkIndex};
 * metadata is used only after a record id has been returned by that index.
 */
public final class FuzzyIndexMatcher {

    private final FuzzyTrademarkIndex index;
    private final Map<Integer, TrademarkRecord> records;
    private final TextNormalizer normalizer;
    private final SoundAlikeMatcher soundAlike;

    public FuzzyIndexMatcher(FuzzyTrademarkIndex index, Collection<TrademarkRecord> records,
                             TextNormalizer normalizer) {
        this.index = Objects.requireNonNull(index, "index");
        this.normalizer = Objects.requireNonNull(normalizer, "normalizer");
        this.records = new LinkedHashMap<>();
        for (TrademarkRecord record : records) {
            if (this.records.putIfAbsent(record.recordId(), record) != null) {
                throw new IllegalArgumentException("duplicate trademark record id " + record.recordId());
            }
        }
        this.soundAlike = new SoundAlikeMatcher(CommonWordFilter.shipped());
    }

    public List<IndexedMatch> find(String listingText) {
        return findTokens(tokens(listingText));
    }

    /** The normalized tokens a caller should pass to {@link #findTokens}. */
    public List<String> tokens(String listingText) {
        return normalizer.tokenTexts(listingText == null ? "" : listingText);
    }

    /** Normalizes one mark for metadata lookups such as the V87 famous-entity source. */
    public String normalizeMark(String mark) {
        return normalizer.normalizeMark(mark == null ? "" : mark);
    }

    /** The input tokens must already be the step-2 normalized lower-case token texts. */
    public List<IndexedMatch> findTokens(List<String> listingTokens) {
        List<String> tokens = List.copyOf(listingTokens == null ? List.of() : listingTokens);
        Map<Integer, IndexedMatch> best = new HashMap<>();
        for (int position = 0; position < tokens.size(); position++) {
            String query = tokens.get(position);
            for (String queryForm : queryForms(query)) {
                for (int recordId : index.candidateRecordIds(queryForm)) {
                    TrademarkRecord record = records.get(recordId);
                    if (record == null) {
                        continue;
                    }
                    List<String> markTokens = normalizer.tokenTexts(record.mark());
                    var score = MatchScore.comparePhrase(tokens, markTokens, record.disclaimedTokenIndexes(), soundAlike);
                    if (score.isEmpty()) {
                        continue;
                    }
                    int[] span = span(tokens, markTokens, score.get(), position);
                    IndexedMatch candidate = new IndexedMatch(record, span[0], span[1], score.get());
                    IndexedMatch previous = best.get(recordId);
                    if (previous == null || better(candidate, previous)) {
                        best.put(recordId, candidate);
                    }
                }
            }
        }
        return best.values().stream()
                .sorted(Comparator.comparingInt((IndexedMatch match) -> match.start())
                        .thenComparing(match -> match.record().mark()))
                .toList();
    }

    private static boolean better(IndexedMatch current, IndexedMatch previous) {
        int score = Double.compare(current.score().markSimilarity(), previous.score().markSimilarity());
        return score > 0 || (score == 0 && current.start() < previous.start());
    }

    private static int[] span(List<String> listing, List<String> mark, MatchScore score, int position) {
        if (mark.size() == 1) {
            for (int i = 0; i < listing.size(); i++) {
                if (MatchScore.compareToken(listing.get(i), mark.get(0), null).isPresent()
                        || listing.get(i).equals(mark.get(0))) {
                    return new int[]{i, i + 1};
                }
            }
            return new int[]{position, position + 1};
        }
        var phrase = PhraseMatcher.find(listing, new PhraseMatcher.MarkPhrase(mark, Set.of()));
        if (phrase.isPresent()) {
            return new int[]{phrase.get().start(), phrase.get().endExclusive()};
        }
        return new int[]{position, Math.min(listing.size(), position + mark.size())};
    }

    private static List<String> queryForms(String token) {
        List<String> forms = new ArrayList<>();
        forms.add(token);
        if (token.endsWith("ies") && token.length() >= 4) {
            forms.add(token.substring(0, token.length() - 3) + "y");
        }
        if (token.endsWith("es") && token.length() >= 3) {
            forms.add(token.substring(0, token.length() - 2));
            forms.add(token.substring(0, token.length() - 1));
        }
        if (token.endsWith("s") && token.length() >= 2) {
            forms.add(token.substring(0, token.length() - 1));
        }
        return forms.stream().distinct().toList();
    }
}
