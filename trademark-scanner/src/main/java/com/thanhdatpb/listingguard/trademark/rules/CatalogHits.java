package com.thanhdatpb.listingguard.trademark.rules;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.match.Similarity;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The catalog lookups of a scan. Input is cut into bounded grams, runs of consecutive tokens inside one field; only
 * grams are sent to the catalog, never a whole field. Exact and phrase matches come from one lookup of all grams of one
 * to {@code max_exact_tokens} tokens (ADR-114; {@code max_ngram_tokens} in a ruleset without that key). Fuzzy candidates
 * are retrieved for the grams of at most {@code max_ngram_tokens} tokens that did not match exactly and are long enough,
 * then scored here with {@link Similarity} against the final threshold.
 */
final class CatalogHits {

    /** A run of consecutive tokens of one field. */
    record Gram(NormalizedField field, int from, int to, String text, int start, int end) {
    }

    record Hit(Gram gram, CatalogMark mark, MatchType type, double score) {
    }

    private CatalogHits() {
    }

    /** The grams that are looked up exactly, or the shorter ones that are also compared fuzzily. */
    static List<Gram> grams(ScanContext context, boolean fuzzy) {
        TrademarkRuleset.Matching matching = context.ruleset().matching();
        int max = fuzzy ? matching.maxNgramTokens() : matching.maxExactTokens();
        List<Gram> grams = new ArrayList<>();
        for (NormalizedField field : context.fields()) {
            List<Token> tokens = field.tokens();
            for (int from = 0; from < tokens.size(); from++) {
                for (int to = from; to < tokens.size() && to - from < max; to++) {
                    grams.add(new Gram(field, from, to, field.join(from, to), tokens.get(from).start(),
                            tokens.get(to).end()));
                }
            }
        }
        return grams;
    }

    static List<Hit> exact(ScanContext context) {
        List<Gram> grams = grams(context, false);
        Set<String> forms = new LinkedHashSet<>();
        grams.forEach(gram -> forms.add(gram.text()));
        Map<String, CatalogMark> found = context.catalog().findExact(forms);

        List<Hit> hits = new ArrayList<>();
        for (Gram gram : grams) {
            CatalogMark mark = found.get(gram.text());
            if (mark != null) {
                MatchType type = mark.tokenCount() == 1 ? MatchType.EXACT : MatchType.PHRASE;
                hits.add(new Hit(gram, mark, type, 1.0));
            }
        }
        return hits;
    }

    static boolean fuzzyEligible(TrademarkRuleset.Matching matching, String form) {
        int chars = form.codePointCount(0, form.length());
        return chars >= matching.fuzzyMinChars() && chars <= matching.fuzzyMaxChars();
    }

    static List<Hit> fuzzy(ScanContext context) {
        TrademarkRuleset.Matching matching = context.ruleset().matching();
        Set<String> exactForms = new HashSet<>();
        context.exactHits().forEach(hit -> exactForms.add(hit.gram().text()));

        List<Gram> eligible = new ArrayList<>();
        Set<String> forms = new LinkedHashSet<>();
        for (Gram gram : grams(context, true)) {
            if (fuzzyEligible(matching, gram.text()) && !exactForms.contains(gram.text()) && context.comparedFuzzily(gram)) {
                eligible.add(gram);
                forms.add(gram.text());
            }
        }
        Map<String, CatalogMark> closest = context.catalog().closest(forms, matching.candidateThreshold(), matching.finalThreshold());

        List<Hit> hits = new ArrayList<>();
        for (Gram gram : eligible) {
            CatalogMark mark = closest.get(gram.text());
            if (mark != null) {
                hits.add(new Hit(gram, mark, MatchType.FUZZY, Similarity.score(gram.text(), mark.normalized())));
            }
        }
        return hits;
    }
}
