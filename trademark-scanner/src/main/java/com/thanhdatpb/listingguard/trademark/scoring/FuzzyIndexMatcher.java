package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.index.FuzzyTrademarkIndex;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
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

/**
 * Step-5 candidate verifier. Retrieval is exclusively delegated to {@link FuzzyTrademarkIndex};
 * metadata is used only after a record id has been returned by that index.
 */
public final class FuzzyIndexMatcher {

    /** Longest window probed against the space-free keys; the index design uses 1-6 word windows. */
    private static final int MAX_WINDOW_TOKENS = 6;
    /** Fewer single letters in a row are ordinary text ("u s", "a b"), not a spelled-out word. */
    private static final int MIN_SPACED_RUN = 3;
    /** Three-letter marks are too often initials to be read out of a longer run of letters. */
    private static final int MIN_SPACED_MARK_LETTERS = 4;

    private final FuzzyTrademarkIndex index;
    private final Map<String, List<Integer>> spaceFreeKeys = new HashMap<>();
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
            List<String> markTokens = normalizer.tokenTexts(record.mark());
            if (markTokens.size() > 1) {
                spaceFreeKeys.computeIfAbsent(String.join("", markTokens), ignored -> new ArrayList<>(1))
                        .add(record.recordId());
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

    /**
     * The input tokens must already be the step-2 normalized lower-case token texts.
     *
     * <p>Single tokens and multi-word windows share one candidate union: the index's exact, fuzzy and
     * phonetic records of every token, the same for every run of spaced-out letters joined into a word,
     * and the multi-word marks whose space-free key equals a window. Retrieval only proposes; a
     * multi-word mark is accepted only when {@link MatchScore#locatePhrase} finds the whole phrase.
     */
    public List<IndexedMatch> findTokens(List<String> listingTokens) {
        List<String> tokens = List.copyOf(listingTokens == null ? List.of() : listingTokens);
        View written = View.asWritten(tokens);
        View joined = View.withSpacedLettersJoined(tokens);
        Map<Integer, IndexedMatch> best = new HashMap<>();
        verify(written, candidates(written), best);
        if (joined != null) {
            verify(joined, candidates(joined), best);
            exactSpacedSubRuns(tokens, best);
        }
        return best.values().stream()
                .sorted(Comparator.comparingInt((IndexedMatch match) -> match.start())
                        .thenComparing(match -> match.record().mark()))
                .toList();
    }

    /** Record id to the first view position that proposed it. */
    private Map<Integer, Integer> candidates(View view) {
        Map<Integer, Integer> found = new LinkedHashMap<>();
        List<String> tokens = view.tokens();
        for (int position = 0; position < tokens.size(); position++) {
            for (String queryForm : queryForms(tokens.get(position))) {
                for (int recordId : index.candidateRecordIds(queryForm)) {
                    found.putIfAbsent(recordId, position);
                }
            }
            StringBuilder window = new StringBuilder();
            for (int end = position; end < tokens.size() && end - position < MAX_WINDOW_TOKENS; end++) {
                window.append(tokens.get(end));
                for (int recordId : spaceFreeKeys.getOrDefault(window.toString(), List.of())) {
                    found.putIfAbsent(recordId, position);
                }
            }
        }
        return found;
    }

    private void verify(View view, Map<Integer, Integer> candidates, Map<Integer, IndexedMatch> best) {
        List<String> tokens = view.tokens();
        candidates.forEach((recordId, position) -> {
            TrademarkRecord record = records.get(recordId);
            if (record == null) {
                return;
            }
            List<String> markTokens = normalizer.tokenTexts(record.mark());
            MatchScore score;
            int start;
            int end;
            if (markTokens.size() > 1) {
                var located = MatchScore.locatePhrase(tokens, markTokens, record.disclaimedTokenIndexes(), soundAlike);
                if (located.isEmpty()) {
                    return;
                }
                score = located.get().score();
                start = located.get().start();
                end = located.get().endExclusive();
            } else {
                var found = MatchScore.comparePhrase(tokens, markTokens, record.disclaimedTokenIndexes(), soundAlike);
                if (found.isEmpty()) {
                    return;
                }
                score = found.get();
                int at = tokenPosition(tokens, markTokens.get(0), position);
                start = at;
                end = at + 1;
            }
            keepBest(best, new IndexedMatch(record, view.originalStart(start), view.originalEnd(end - 1), score));
        });
    }

    /**
     * A one-word mark spelled out inside a longer run of single letters ("a z o r v e x"), where joining
     * the whole run would glue a neighbouring letter to it. Only an exact spelling counts.
     */
    private void exactSpacedSubRuns(List<String> tokens, Map<Integer, IndexedMatch> best) {
        for (int start = 0; start < tokens.size(); start++) {
            StringBuilder letters = new StringBuilder();
            for (int end = start; end < tokens.size() && View.isSingleLetter(tokens.get(end)); end++) {
                letters.append(tokens.get(end));
                if (end - start + 1 < MIN_SPACED_MARK_LETTERS) {
                    continue;
                }
                String word = letters.toString();
                for (int recordId : index.exactLookup(word)) {
                    TrademarkRecord record = records.get(recordId);
                    if (record == null || !normalizer.tokenTexts(record.mark()).equals(List.of(word))) {
                        continue;
                    }
                    keepBest(best, new IndexedMatch(record, start, end + 1,
                            new MatchScore(MatchScore.EXACT, MatchType.EXACT, "spaced-letters")));
                }
            }
        }
    }

    private static void keepBest(Map<Integer, IndexedMatch> best, IndexedMatch candidate) {
        IndexedMatch previous = best.get(candidate.record().recordId());
        if (previous == null || better(candidate, previous)) {
            best.put(candidate.record().recordId(), candidate);
        }
    }

    private static boolean better(IndexedMatch current, IndexedMatch previous) {
        int score = Double.compare(current.score().markSimilarity(), previous.score().markSimilarity());
        return score > 0 || (score == 0 && current.start() < previous.start());
    }

    private static int tokenPosition(List<String> listing, String markToken, int position) {
        for (int i = 0; i < listing.size(); i++) {
            if (MatchScore.compareToken(listing.get(i), markToken, null).isPresent()) {
                return i;
            }
        }
        return position;
    }

    /**
     * A token sequence to match against, with the span of listing tokens behind every entry.
     * {@code starts[i]} is inclusive, {@code ends[i]} exclusive.
     */
    private record View(List<String> tokens, int[] starts, int[] ends) {

        static View asWritten(List<String> tokens) {
            int[] starts = new int[tokens.size()];
            int[] ends = new int[tokens.size()];
            for (int i = 0; i < starts.length; i++) {
                starts[i] = i;
                ends[i] = i + 1;
            }
            return new View(tokens, starts, ends);
        }

        /** The tokens with every run of at least three single letters joined; null when there is none. */
        static View withSpacedLettersJoined(List<String> tokens) {
            List<String> joined = new ArrayList<>();
            int[] starts = new int[tokens.size()];
            int[] ends = new int[tokens.size()];
            boolean changed = false;
            int i = 0;
            while (i < tokens.size()) {
                int end = i;
                while (end < tokens.size() && isSingleLetter(tokens.get(end))) {
                    end++;
                }
                if (end - i < MIN_SPACED_RUN) {
                    end = i + 1;
                } else {
                    changed = true;
                }
                starts[joined.size()] = i;
                ends[joined.size()] = end;
                joined.add(String.join("", tokens.subList(i, end)));
                i = end;
            }
            return changed ? new View(List.copyOf(joined), starts, ends) : null;
        }

        static boolean isSingleLetter(String token) {
            return token.codePointCount(0, token.length()) == 1 && Character.isLetter(token.codePointAt(0));
        }

        int originalStart(int token) {
            return starts[token];
        }

        int originalEnd(int token) {
            return ends[token];
        }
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
