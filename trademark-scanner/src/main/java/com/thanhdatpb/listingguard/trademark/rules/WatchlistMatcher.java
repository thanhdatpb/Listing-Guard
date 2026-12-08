package com.thanhdatpb.listingguard.trademark.rules;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistMatch;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * The {@code watchlist_match} rule (ADR-031). The mark and every alias of each entry are normalized with the ruleset's
 * normalizer, as catalog marks are; a form matches where the same sequence of normalized tokens appears in one scanned field. A
 * form is as long as it is (no n-gram limit), and there is no fuzzy match. When two entries share a form (the API refuses that,
 * so only a normalization change can cause it), the entry with the lower id wins.
 *
 * <p>A match that lies inside one of its entry's safe-context phrases (FP-1, ADR-088) is not reported: with
 * {@code WORD_BOUNDARY} the phrase must occur as a run of whole words containing the match; with {@code SUBSTRING} it must
 * occur as a raw substring of the normalized field containing the match.
 */
public final class WatchlistMatcher {

    private record Form(WatchlistEntry entry, String alias) {
    }

    /** One normalized safe-context phrase: its tokens and the same tokens joined by one space. */
    private record SafePhrase(List<String> tokens, String joined) {
    }

    /** A field's normalized text with the start of every token in it, for the substring test. */
    private record JoinedField(String text, int[] offsets) {
    }

    private WatchlistMatcher() {
    }

    /** The candidates of the watchlist in the context's fields, at the settings' minimum level. Empty for an empty watchlist. */
    public static List<Candidate> candidates(ScanContext context, Watchlist watchlist, TextNormalizer normalizer) {
        return prepare(watchlist, normalizer).apply(context);
    }

    /** Normalizes the same watchlist once for a batch of independent fields. */
    public static Function<ScanContext, List<Candidate>> prepare(Watchlist watchlist, TextNormalizer normalizer) {
        if (watchlist.isEmpty()) {
            return context -> List.of();
        }
        Map<String, Form> forms = new HashMap<>();
        TreeSet<Integer> lengths = new TreeSet<>();
        Map<WatchlistEntry, List<SafePhrase>> safe = new HashMap<>();
        for (WatchlistEntry entry : watchlist.entries()) {
            add(forms, lengths, normalizer, entry.mark(), new Form(entry, null));
            for (String alias : entry.aliases()) {
                add(forms, lengths, normalizer, alias, new Form(entry, alias));
            }
            List<SafePhrase> phrases = phrases(entry, normalizer);
            if (!phrases.isEmpty()) {
                safe.put(entry, phrases);
            }
        }
        return context -> candidates(context, forms, lengths, safe, watchlist.settings().minimumRisk());
    }

    private static List<SafePhrase> phrases(WatchlistEntry entry, TextNormalizer normalizer) {
        List<SafePhrase> phrases = new ArrayList<>();
        for (String context : entry.safeContexts()) {
            List<String> tokens = normalizer.tokenTexts(context);
            if (!tokens.isEmpty()) {
                phrases.add(new SafePhrase(tokens, String.join(" ", tokens)));
            }
        }
        return phrases;
    }

    private static List<Candidate> candidates(ScanContext context, Map<String, Form> forms,
                                              TreeSet<Integer> lengths, Map<WatchlistEntry, List<SafePhrase>> safe,
                                              RiskLevel minimum) {
        List<Candidate> candidates = new ArrayList<>();
        Map<NormalizedField, JoinedField> joined = new HashMap<>();
        for (NormalizedField field : context.fields()) {
            List<Token> tokens = field.tokens();
            for (int length : lengths) {
                for (int from = 0; from + length <= tokens.size(); from++) {
                    int to = from + length - 1;
                    String gram = field.join(from, to);
                    Form form = forms.get(gram);
                    if (form == null) {
                        continue;
                    }
                    WatchlistEntry entry = form.entry();
                    if (isSafe(entry, safe, field, tokens, joined, from, to)) {
                        continue;
                    }
                    int start = tokens.get(from).start();
                    int end = tokens.get(to).end();
                    Map<String, String> placeholders = Map.of(
                            "token", context.snippet(field, start, end),
                            "field", field.name(),
                            "mark", entry.mark(),
                            "alias", form.alias() == null ? "" : form.alias(),
                            "note", entry.note() == null ? "" : entry.note());
                    candidates.add(new Candidate(RuleIds.WATCHLIST_MATCH, minimum, field.name(), from, to, start, end, gram,
                            entry.mark(), length == 1 ? MatchType.EXACT : MatchType.PHRASE, 1.0, placeholders, false,
                            List.of(), entry.sourceIds(), List.of(), WatchlistMatch.of(entry, form.alias()), null));
                }
            }
        }
        return candidates;
    }

    /**
     * Raises each watchlist candidate to the highest level of any other candidate that overlaps it: the watchlist level is a
     * minimum, and the watchlist finding must not lose its span (and its note) to a higher catalog match.
     */
    public static List<Candidate> raise(List<Candidate> candidates) {
        List<Candidate> result = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            if (!RuleIds.WATCHLIST_MATCH.equals(candidate.ruleId())) {
                result.add(candidate);
                continue;
            }
            RiskLevel level = candidate.risk();
            for (Candidate other : candidates) {
                if (!RuleIds.WATCHLIST_MATCH.equals(other.ruleId()) && other.overlaps(candidate)) {
                    level = RiskLevel.higher(level, other.risk());
                }
            }
            result.add(level == candidate.risk() ? candidate : candidate.withRisk(level));
        }
        return result;
    }

    /** Whether the match at {@code [from, to]} in {@code field} lies inside one of the entry's safe-context phrases. */
    private static boolean isSafe(WatchlistEntry entry, Map<WatchlistEntry, List<SafePhrase>> safe, NormalizedField field,
                                  List<Token> tokens, Map<NormalizedField, JoinedField> joined, int from, int to) {
        List<SafePhrase> phrases = safe.get(entry);
        if (phrases == null) {
            return false;
        }
        for (SafePhrase phrase : phrases) {
            if (entry.matchType() == WatchlistEntry.MatchKind.SUBSTRING) {
                if (substringContains(field, tokens, joined, phrase, from, to)) {
                    return true;
                }
            } else if (wordBoundaryContains(tokens, phrase.tokens(), from, to)) {
                return true;
            }
        }
        return false;
    }

    /** The phrase occurs as a run of whole tokens that contains the match. */
    private static boolean wordBoundaryContains(List<Token> tokens, List<String> phrase, int from, int to) {
        int length = phrase.size();
        for (int start = 0; start + length <= tokens.size(); start++) {
            if (start > from) {
                return false;
            }
            boolean matches = true;
            for (int i = 0; i < length; i++) {
                if (!tokens.get(start + i).text().equals(phrase.get(i))) {
                    matches = false;
                    break;
                }
            }
            if (matches && start <= from && to <= start + length - 1) {
                return true;
            }
        }
        return false;
    }

    /** The phrase occurs as a raw substring of the normalized field that contains the match. */
    private static boolean substringContains(NormalizedField field, List<Token> tokens, Map<NormalizedField, JoinedField> joined,
                                             SafePhrase phrase, int from, int to) {
        JoinedField text = joined.computeIfAbsent(field, f -> {
            int[] offsets = new int[tokens.size()];
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < tokens.size(); i++) {
                if (i > 0) {
                    out.append(' ');
                }
                offsets[i] = out.length();
                out.append(tokens.get(i).text());
            }
            return new JoinedField(out.toString(), offsets);
        });
        int matchStart = text.offsets()[from];
        int matchEnd = text.offsets()[to] + tokens.get(to).text().length();
        int at = text.text().indexOf(phrase.joined());
        while (at >= 0) {
            if (at <= matchStart && matchEnd <= at + phrase.joined().length()) {
                return true;
            }
            at = text.text().indexOf(phrase.joined(), at + 1);
        }
        return false;
    }

    private static void add(Map<String, Form> forms, TreeSet<Integer> lengths, TextNormalizer normalizer, String text, Form form) {
        String normalized = normalizer.normalizeMark(text);
        if (normalized.isEmpty()) {
            return;
        }
        if (forms.putIfAbsent(normalized, form) == null) {
            lengths.add(normalized.split(" ", -1).length);
        }
    }
}
