package com.thanhdatpb.listingguard.trademark.rules;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.config.FamousNameSettings;
import com.thanhdatpb.listingguard.trademark.config.OrdinaryWords;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
import com.thanhdatpb.listingguard.trademark.scoring.MisspelledBrands;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Names of the lists of well-known names (ADR-115). It needs no catalog, like the watchlist, and a finding has no source record: being on a list says nothing about
 * a registration. Where the catalog finds the same place, {@link Precedence} keeps the one of the higher level.
 */
final class FamousNameRule implements TrademarkRule {

    /** What to write instead of the name, for the scanner; empty when the list does not say. */
    static final String INSTEAD = "instead";
    /** The placeholder that tells the scanner which group's sentence to use. */
    static final String GROUP = "group";

    private final FamousNames names;
    /** Null when the ruleset looks for no misspelled brand (ADR-131). */
    private final MisspelledBrands misspellings;

    FamousNameRule(TrademarkRuleset ruleset) {
        this.names = new FamousNames(ruleset.famousName(), ruleset.normalization());
        OrdinaryWords ordinary = ruleset.ordinaryWords();
        this.misspellings = ordinary.misspelledBrands().isEmpty() ? null
                : new MisspelledBrands(ordinary.misspelledBrands(), new TextNormalizer(ruleset.normalization()), ordinary::isOrdinary);
    }

    @Override
    public String id() {
        return RuleIds.FAMOUS_NAME;
    }

    @Override
    public Set<String> cuesIn(List<List<String>> texts) {
        return names.cuesIn(texts);
    }

    @Override
    public List<Candidate> apply(ScanContext context, List<Candidate> soFar) {
        FamousNameSettings settings = context.ruleset().famousName();
        List<NormalizedField> fields = context.fields();
        List<Candidate> result = new ArrayList<>(soFar);
        List<List<String>> texts = fields.stream().map(field -> field.tokens().stream().map(Token::text).toList()).toList();
        for (FamousNames.Match match : names.find(texts, context::beside)) {
            RiskLevel risk = settings.of(match.group()).risk();
            if (match.review() && risk == RiskLevel.HIGH) {
                risk = RiskLevel.MEDIUM;
            }
            result.add(candidate(context, match.group(), risk, match.text(), match.start(), match.endExclusive(), match.name(), match.detail(), match.instead()));
        }
        if (misspellings != null) {
            RiskLevel risk = settings.of(FamousNames.Group.BRAND_MISSPELLED).risk();
            for (MisspelledBrands.Match match : misspellings.find(texts)) {
                result.add(candidate(context, FamousNames.Group.BRAND_MISSPELLED, risk, match.text(), match.start(), match.endExclusive(), match.brand(), "", ""));
            }
        }
        return result;
    }

    private Candidate candidate(ScanContext context, FamousNames.Group group, RiskLevel risk, int text, int from, int endExclusive, String name, String detail,
                                String instead) {
        NormalizedField field = context.fields().get(text);
        int last = endExclusive - 1;
        int start = field.tokens().get(from).start();
        int end = field.tokens().get(last).end();
        return new Candidate(id(), risk, field.name(), from, last, start, end, field.join(from, last), name, from == last ? MatchType.EXACT : MatchType.PHRASE, 1.0,
                Map.of(GROUP, group.name(), "token", context.snippet(field, start, end), "field", field.name(), "name", name, "detail", detail, INSTEAD, instead),
                false, List.of());
    }
}
