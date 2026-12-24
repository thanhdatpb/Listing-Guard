package com.thanhdatpb.listingguard.trademark.rules;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.config.FamousNameSettings;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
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

    FamousNameRule(TrademarkRuleset ruleset) {
        this.names = new FamousNames(ruleset.famousName(), ruleset.normalization());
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
        for (FamousNames.Match match : names.find(fields.stream().map(field -> field.tokens().stream().map(Token::text).toList()).toList(), context::beside)) {
            NormalizedField field = fields.get(match.text());
            int last = match.endExclusive() - 1;
            RiskLevel risk = settings.of(match.group()).risk();
            if (match.review() && risk == RiskLevel.HIGH) {
                risk = RiskLevel.MEDIUM;
            }
            int start = field.tokens().get(match.start()).start();
            int end = field.tokens().get(last).end();
            result.add(new Candidate(id(), risk, field.name(), match.start(), last, start, end, field.join(match.start(), last), match.name(),
                    match.start() == last ? MatchType.EXACT : MatchType.PHRASE, 1.0,
                    Map.of(GROUP, match.group().name(), "token", context.snippet(field, start, end), "field", field.name(), "name", match.name(), "detail", match.detail(),
                            INSTEAD, match.instead()),
                    false, List.of()));
        }
        return result;
    }
}
