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
import java.util.HashSet;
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
    /** The words of the lists this rule reads and of the brands whose misspelling it finds. */
    private final Set<String> listWords;

    FamousNameRule(TrademarkRuleset ruleset) {
        this.names = new FamousNames(ruleset.famousName(), ruleset.normalization());
        OrdinaryWords ordinary = ruleset.ordinaryWords();
        TextNormalizer normalizer = new TextNormalizer(ruleset.normalization());
        this.misspellings = ordinary.misspelledBrands().isEmpty() ? null
                : new MisspelledBrands(ordinary.misspelledBrands(), normalizer, ordinary::isOrdinary);
        Set<String> words = new HashSet<>(names.listWords());
        ordinary.misspelledBrands().forEach(brand -> words.addAll(normalizer.tokenTexts(brand)));
        this.listWords = Set.copyOf(words);
    }

    @Override
    public Set<String> listWords() {
        return listWords;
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
            if (match.group() == FamousNames.Group.CHARACTER_ORDINARY_SENSE && !writtenAsName(context, settings, match)) {
                continue;
            }
            // a full name is FULL_NAME in the fields the ruleset names and in printed text; elsewhere it is a person's name as of the Wikidata snapshot
            FamousNames.Group group = match.group() == FamousNames.Group.FULL_NAME && !context.printed() && !fullNameField(settings, fields.get(match.text()))
                    ? FamousNames.Group.PERSON : match.group();
            RiskLevel risk = settings.of(group).risk();
            if (match.review() && risk == RiskLevel.HIGH) {
                risk = RiskLevel.MEDIUM;
            }
            result.add(candidate(context, group, risk, match.text(), match.start(), match.endExclusive(), match.name(), match.detail(), match.instead()));
        }
        if (misspellings != null) {
            RiskLevel risk = settings.of(FamousNames.Group.BRAND_MISSPELLED).risk();
            for (MisspelledBrands.Match match : misspellings.find(texts)) {
                result.add(candidate(context, FamousNames.Group.BRAND_MISSPELLED, risk, match.text(), match.start(), match.endExclusive(), match.brand(), "", ""));
            }
        }
        return result;
    }

    private static boolean fullNameField(FamousNameSettings settings, NormalizedField field) {
        int bracket = field.name().indexOf('[');
        return settings.fullNameFields().contains(bracket < 0 ? field.name() : field.name().substring(0, bracket));
    }

    /** A name that is mostly ordinary English (ADR-134) counts without a cue only where it is written as a name; every other name as before. */
    private static boolean writtenAsName(ScanContext context, FamousNameSettings settings, FamousNames.Match match) {
        NormalizedField field = context.fields().get(match.text());
        int last = match.endExclusive() - 1;
        FamousNameSettings.Guard guard = settings.guards().get(field.join(match.start(), last));
        return guard == null || guard.writtenAsName(field.name(),
                field.text().substring(field.tokens().get(match.start()).start(), field.tokens().get(last).end()), context.printed());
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
