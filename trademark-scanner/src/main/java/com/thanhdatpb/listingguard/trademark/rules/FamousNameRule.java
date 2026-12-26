package com.thanhdatpb.listingguard.trademark.rules;

import com.thanhdatpb.listingguard.trademark.AdjustmentReason;
import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.RiskAdjustment;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.config.FamousNameSettings;
import com.thanhdatpb.listingguard.trademark.config.OrdinaryWords;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.Templates;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
import com.thanhdatpb.listingguard.trademark.scoring.Layout;
import com.thanhdatpb.listingguard.trademark.scoring.MisspelledBrands;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Names of the lists of well-known names (ADR-115). It needs no catalog, like the watchlist, and a finding claims a registration only where the catalog holds the
 * same words (ADR-138). Where the catalog finds the same place, {@link Precedence} keeps the one of the higher level.
 */
final class FamousNameRule implements TrademarkRule {

    /** What to write instead of the name, for the scanner; empty when the list does not say. */
    static final String INSTEAD = "instead";
    /** The placeholder that tells the scanner which group's sentence to use. */
    static final String GROUP = "group";
    /** What kind of name it is, in the ruleset's words, and the sentence about the catalog's mark (ADR-138). */
    private static final String KIND = "kind";
    private static final String CATALOG = "catalog";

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
        FamousNameSettings.Fame fame = settings.fame();
        List<NormalizedField> fields = context.fields();
        List<Candidate> result = new ArrayList<>(soFar);
        List<List<String>> texts = fields.stream().map(field -> field.tokens().stream().map(Token::text).toList()).toList();
        // ADR-144: null before 2026-12m, and then nothing is read by its place
        FamousNameSettings.Places places = settings.places();
        Layout layout = places == null ? Layout.NONE : Layout.of(fields, context.printed(), places.proseCueWords());
        List<FamousNames.Match> matches = names.find(texts, context::beside, context.printed(), context.manyMarks(), layout);
        Set<FamousNames.Match> titles = new HashSet<>();
        Set<String> required = new HashSet<>();
        if (settings.variants() != null) {
            for (var match : matches) {
                if (names.uncuedTitle(match, texts, context::beside, layout)) {
                    titles.add(match);
                }
                // with the list of ADR-144 an everyday title is lowered whatever the catalog holds
                if (places == null && titles.contains(match) || match.group() == FamousNames.Group.PHRASE_ORDINARY_SENSE) {
                    required.add(names.canonical(match));
                }
            }
        }
        Map<String, CatalogMark> marks = new HashMap<>();
        if (context.catalog() != null && !required.isEmpty()) {
            for (var hit : context.exactHits()) {
                marks.put(hit.mark().normalized(), hit.mark());
            }
            required.removeAll(context.lookupForms(false).toList());
            if (!required.isEmpty()) {
                marks.putAll(context.catalog().findExact(required));
            }
        }
        for (FamousNames.Match match : matches) {
            if (match.group() == FamousNames.Group.CHARACTER_ORDINARY_SENSE && !writtenAsName(context, settings, match)) {
                continue;
            }
            NormalizedField field = fields.get(match.text());
            // ADR-138: without a word of its field an everyday word is a name only in the title, or as the whole printed text
            if (match.group() == FamousNames.Group.EVERYDAY_NAME && !(context.printed()
                    ? match.start() == 0 && match.endExclusive() == field.tokens().size() : base(field.name()).equals("title"))) {
                continue;
            }
            // a full name is FULL_NAME in the fields the ruleset names and in printed text; elsewhere it is a person's name as of the Wikidata snapshot
            FamousNames.Group group = match.group() == FamousNames.Group.FULL_NAME && !context.printed() && !settings.fullNameFields().contains(base(field.name()))
                    ? FamousNames.Group.PERSON : match.group();
            RiskLevel risk = settings.of(group).risk();
            // a match to review is "Nên xem"; with ADR-138 so is a name outside the fields buyers and marketplaces read first
            if (risk == RiskLevel.HIGH && (match.review() || fame != null && !context.printed() && !fame.fields().contains(base(field.name())))) {
                risk = RiskLevel.MEDIUM;
            }
            if (settings.variants() != null && (titles.contains(match) || group == FamousNames.Group.PHRASE_ORDINARY_SENSE)) {
                CatalogMark mark = marks.get(names.canonical(match));
                boolean live = mark != null && (mark.status() == MarkStatus.REGISTERED || mark.status() == MarkStatus.PENDING);
                if (titles.contains(match)) {
                    boolean prominent = context.printed() ? match.start() == 0 && match.endExclusive() == field.tokens().size()
                            : base(field.name()).equals("title");
                    if (places != null || !live || mark.niceClasses().stream().distinct().filter(settings.variants().podClasses()::contains).count()
                            < settings.variants().titleClasses()) {
                        risk = prominent ? RiskLevel.MEDIUM : RiskLevel.LOW;
                        cap(result, field.name(), match, risk);
                        // ADR-144: in a tag or a sentence everyday words are no name, so the rule says nothing of its own
                        if (places != null && !prominent) {
                            continue;
                        }
                    }
                } else if (live) {
                    group = FamousNames.Group.CATCHPHRASE;
                    risk = settings.of(group).risk();
                }
            }
            Candidate candidate = candidate(context, group, risk, match.text(), match.start(), match.endExclusive(), match.name(), match.detail(), match.instead(),
                    fame == null ? "" : fame.kinds().getOrDefault(match.kind(), ""));
            result.add(fame == null ? candidate : withCatalog(fame, soFar, candidate));
        }
        if (misspellings != null) {
            RiskLevel risk = settings.of(FamousNames.Group.BRAND_MISSPELLED).risk();
            for (MisspelledBrands.Match match : misspellings.find(texts)) {
                if (layout.crosses(match.text(), match.start(), match.endExclusive())) {
                    continue;
                }
                result.add(candidate(context, FamousNames.Group.BRAND_MISSPELLED, risk, match.text(), match.start(), match.endExclusive(), match.brand(), "", "", ""));
            }
        }
        if (fame != null) {
            result.replaceAll(candidate -> otherSense(context, fame, texts, candidate));
            // ADR-139: words of goods, of a plain sense or of a full historic name make a finding information
            List<List<FamousNames.Historic>> historic = texts.stream().map(names::historic).toList();
            addEstates(context, settings, historic, soFar, result);
            result.replaceAll(candidate -> plainOrHistoric(context, fame, texts, historic, candidate));
        }
        return result;
    }

    /** The catalog's mark of the same words at the same place is no higher than what the words are read as. */
    private static void cap(List<Candidate> result, String field, FamousNames.Match match, RiskLevel cap) {
        result.replaceAll(old -> (old.ruleId().equals(RuleIds.CATALOG_EXACT) || old.ruleId().equals(RuleIds.CATALOG_PHRASE))
                && old.field().equals(field) && old.tokenFrom() == match.start() && old.tokenTo() + 1 == match.endExclusive()
                && old.risk().ordinal() > cap.ordinal() ? old.withRisk(cap) : old);
    }

    /** A name whose estate enforces it that no list reports is reported as a person, which the step after caps at "Nên xem". */
    private void addEstates(ScanContext context, FamousNameSettings settings, List<List<FamousNames.Historic>> historic, List<Candidate> soFar,
                            List<Candidate> result) {
        for (int text = 0; text < historic.size(); text++) {
            String field = context.fields().get(text).name();
            for (FamousNames.Historic name : historic.get(text)) {
                if (!name.estate() || brandField(field) || result.stream().anyMatch(other -> other.ruleId().equals(id()) && other.field().equals(field)
                        && other.tokenFrom() < name.endExclusive() && name.start() <= other.tokenTo())) {
                    continue;
                }
                result.add(withCatalog(settings.fame(), soFar, candidate(context, FamousNames.Group.PERSON, settings.of(FamousNames.Group.PERSON).risk(), text,
                        name.start(), name.endExclusive(), name.name(), "", "", settings.fame().kinds().get("person"))));
            }
        }
    }

    /**
     * ADR-139: beside a word of goods or of the plain sense, and inside the full name of a person who died before 1930 or of a place, a finding is information;
     * inside a name whose estate enforces it, it is "Nên xem" at most.
     */
    private Candidate plainOrHistoric(ScanContext context, FamousNameSettings.Fame fame, List<List<String>> texts, List<List<FamousNames.Historic>> historic,
                                      Candidate candidate) {
        // in the brand or the shop name the words stand as a brand
        if (candidate.risk() == RiskLevel.LOW || brandField(candidate.field())) {
            return candidate;
        }
        int text = textOf(context, candidate);
        String mark = mark(candidate);
        String word = names.plainWord(texts.get(text), candidate.tokenFrom(), candidate.tokenTo() + 1);
        List<FamousNames.Historic> covering = historic.get(text).stream()
                .filter(name -> name.start() <= candidate.tokenFrom() && candidate.tokenTo() < name.endExclusive()).toList();
        if (word != null) {
            return lowered(candidate, RiskLevel.LOW, AdjustmentReason.OTHER_SENSE, Templates.fill(fame.plainNote(), Map.of("mark", mark, "word", word)));
        }
        if (covering.isEmpty()) {
            return candidate;
        }
        FamousNames.Historic name = covering.stream().filter(FamousNames.Historic::estate).findFirst().orElse(covering.get(0));
        RiskLevel level = name.estate() ? RiskLevel.MEDIUM : RiskLevel.LOW;
        return candidate.risk().ordinal() <= level.ordinal() ? candidate : lowered(candidate, level, AdjustmentReason.HISTORIC_NAME,
                Templates.fill(name.estate() ? fame.estateNote() : fame.historicNote(), Map.of("mark", mark, "name", name.name())));
    }

    /** One more reason a finding is lower, with the level the rule assigned (ADR-009). */
    private static Candidate lowered(Candidate candidate, RiskLevel level, AdjustmentReason reason, String note) {
        List<RiskAdjustment> adjustments = new ArrayList<>(candidate.riskAdjustments());
        RiskLevel from = adjustments.isEmpty() ? candidate.risk() : adjustments.get(0).from();
        adjustments.add(new RiskAdjustment(reason, from, level, note));
        return candidate.withAdjustment(level, adjustments);
    }

    private static boolean brandField(String field) {
        return field.equals("brand") || field.equals("shop_name");
    }

    private static int textOf(ScanContext context, Candidate candidate) {
        int text = 0;
        while (!context.fields().get(text).name().equals(candidate.field())) {
            text++;
        }
        return text;
    }

    /** The field's name without the index of a list item: {@code tags} for {@code tags[2]}. */
    private static String base(String field) {
        int bracket = field.indexOf('[');
        return bracket < 0 ? field : field.substring(0, bracket);
    }

    /** A name that is mostly ordinary English (ADR-134) counts without a cue only where it is written as a name; every other name as before. */
    private static boolean writtenAsName(ScanContext context, FamousNameSettings settings, FamousNames.Match match) {
        NormalizedField field = context.fields().get(match.text());
        int last = match.endExclusive() - 1;
        FamousNameSettings.Guard guard = settings.guards().get(field.join(match.start(), last));
        return guard == null || guard.writtenAsName(field.name(),
                field.text().substring(field.tokens().get(match.start()).start(), field.tokens().get(last).end()), context.printed());
    }

    /** The catalog holds the same words at the same place: the finding keeps the records and says so (ADR-138). */
    private static Candidate withCatalog(FamousNameSettings.Fame fame, List<Candidate> soFar, Candidate candidate) {
        List<Candidate> marks = soFar.stream().filter(other -> other.mark() != null && RuleIds.CATALOG.contains(other.ruleId())
                && other.field().equals(candidate.field()) && other.start() == candidate.start() && other.end() == candidate.end()).toList();
        if (marks.isEmpty()) {
            return candidate;
        }
        Map<String, String> placeholders = new HashMap<>(candidate.placeholders());
        placeholders.put(CATALOG, " " + Templates.fill(fame.catalogNote(), Map.of("mark", marks.get(0).mark())));
        return new Candidate(candidate.ruleId(), candidate.risk(), candidate.field(), candidate.tokenFrom(), candidate.tokenTo(), candidate.start(), candidate.end(),
                candidate.normalizedToken(), candidate.mark(), candidate.type(), candidate.score(), placeholders, candidate.insideColorPhrase(),
                candidate.otherRuleIds(), marks.stream().flatMap(mark -> mark.sourceIds().stream()).distinct().toList());
    }

    /** A level of "Cần sửa ngay" beside a word of another sense of the same words, such as an animal or a train, is "Nên xem" (ADR-138). */
    private Candidate otherSense(ScanContext context, FamousNameSettings.Fame fame, List<List<String>> texts, Candidate candidate) {
        // in the brand or the shop name the words stand as a brand, whatever else the listing says
        if (candidate.risk() != RiskLevel.HIGH || brandField(candidate.field())) {
            return candidate;
        }
        String word = names.otherSense(candidate.normalizedToken(), texts, context::beside, textOf(context, candidate), candidate.tokenFrom(),
                candidate.tokenTo() + 1);
        if (word == null) {
            return candidate;
        }
        return lowered(candidate, RiskLevel.MEDIUM, AdjustmentReason.OTHER_SENSE, Templates.fill(fame.senseNote(), Map.of("mark", mark(candidate), "word", word)));
    }

    private static String mark(Candidate candidate) {
        return candidate.mark() == null ? candidate.normalizedToken() : candidate.mark();
    }

    private Candidate candidate(ScanContext context, FamousNames.Group group, RiskLevel risk, int text, int from, int endExclusive, String name, String detail,
                                String instead, String kind) {
        NormalizedField field = context.fields().get(text);
        int last = endExclusive - 1;
        int start = field.tokens().get(from).start();
        int end = field.tokens().get(last).end();
        return new Candidate(id(), risk, field.name(), from, last, start, end, field.join(from, last), name, from == last ? MatchType.EXACT : MatchType.PHRASE, 1.0,
                Map.of(GROUP, group.name(), "token", context.snippet(field, start, end), "field", field.name(), "name", name, "detail", detail, INSTEAD, instead,
                        KIND, kind, CATALOG, ""),
                false, List.of());
    }
}
