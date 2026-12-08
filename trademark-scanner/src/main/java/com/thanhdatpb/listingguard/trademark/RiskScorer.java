package com.thanhdatpb.listingguard.trademark;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.DistinctivenessSignals;
import com.thanhdatpb.listingguard.trademark.catalog.EnrichedMarkSignals;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.config.RiskScorerConfig;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The trademark risk scorer v0 (ADR-092): a weighted 0–100 score for one catalog finding, from the hand-set
 * weights of the ruleset's {@code risk_scorer} section. Deterministic, no I/O, no LLM. It runs in shadow mode
 * only: the caller records the score, the proposed level and the top three reasons in evidence while the
 * reported level stays unchanged.
 *
 * <p>Call only for catalog findings ({@code catalog_exact} / {@code catalog_phrase} / {@code catalog_fuzzy}).
 * A watchlist finding is never scored (ADR-092 §8: it stays HIGH) and a context finding has no mark to score.
 *
 * <p>Features, in evaluation order (the order {@code missingFeatures} lists them in, and the tie-break of the
 * top three reasons): the per-mark features from {@link DistinctivenessSignals} and the mark's status and Nice
 * classes, the use in the listing from the matched field, and the goods overlap with the listing's product
 * type. A feature with no data contributes 0 and is listed as missing; missing data never raises the risk.
 *
 * <p>The step-3 data bundle plugs in through {@link EnrichedMarkSignals.EnrichedSignalsLookup}: a non-null
 * signal overrides the matching distinctiveness value for that feature, a null field falls back to it. Until
 * the bundle exists the lookup is null and every bundle-only feature is neutral. Three bundle-only features —
 * word frequency, disclaimed word, Supplemental Register — are carried by
 * {@link EnrichedMarkSignals} but not scored in v0: no data source for them exists on {@code main} yet, and
 * they stay neutral until steps 4–5 calibrate weights for them. The owner-based tier (ADR-046/054) is
 * deliberately not a feature: it would double-count the serial and owner counts already in the score
 * (ADR-092 §1.1).
 */
public final class RiskScorer {

    /** Feature names, as the weights name them in the ruleset; the same names evidence records. */
    public static final String SAME_MARK_COUNT = "same_mark_count";
    public static final String OWNER_COUNT = "owner_count_same_mark";
    public static final String DICTIONARY_WORD = "dictionary_word";
    public static final String MARK_KIND = "mark_kind";
    public static final String STATUS = "status";
    public static final String FIELD = "field";
    public static final String TITLE_START = "title_start";
    public static final String ALL_CAPS = "all_caps";
    public static final String MULTI_WORD = "multi_word";
    public static final String NOT_NEXT_TO_PRODUCT_WORD = "not_next_to_product_word";
    public static final String INSPIRED_STYLE_DUPE = "inspired_style_dupe";
    public static final String GOODS_OVERLAP = "goods_overlap";

    private final RiskScorerConfig config;
    private final EnrichedMarkSignals.EnrichedSignalsLookup lookup;

    /**
     * @param config the {@code risk_scorer} section of the ruleset being served; never null
     * @param lookup the step-3 bundle lookup, or null until the bundle exists (then every bundle-only feature
     *               is neutral and recorded as missing)
     */
    public RiskScorer(RiskScorerConfig config, EnrichedMarkSignals.EnrichedSignalsLookup lookup) {
        if (config == null) {
            throw new IllegalArgumentException("RiskScorer needs the risk_scorer section of a ruleset");
        }
        this.config = config;
        this.lookup = lookup;
    }

    /** The scorer version, from the ruleset: {@code risk-scorer-0} for v0. */
    public String version() {
        return config.version();
    }

    /** One finding to score: the matched mark, where it matched, and the level the ruleset assigned it. */
    public record Input(CatalogMark mark, String field, NormalizedField normalizedField, int tokenFrom, int tokenTo,
                        int start, int end, Set<Integer> productClasses, RiskLevel rulesetLevel) {
    }

    public RiskScore score(TrademarkRuleset ruleset, Input input) {
        DistinctivenessSignals signals = input.mark().distinctiveness();
        EnrichedMarkSignals enriched = null;
        if (lookup != null) {
            try {
                enriched = lookup.lookup(input.mark());
            } catch (RuntimeException e) {
                // a bundle lookup that fails must not fail the scan: the features read as missing
                enriched = null;
            }
        }
        List<Contribution> contributions = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        RiskScorerConfig.Weights weights = config.weights();

        Long serials = enriched != null && enriched.sameMarkCount() != null
                ? enriched.sameMarkCount() : signals == null ? null : signals.sameMarkCount();
        if (serials == null) {
            missing.add(SAME_MARK_COUNT);
        } else {
            int points = serials == 1 ? weights.sameMarkCount().one() : serials <= 5 ? weights.sameMarkCount().few()
                    : serials <= 20 ? weights.sameMarkCount().many() : weights.sameMarkCount().crowded();
            contributions.add(new Contribution(SAME_MARK_COUNT, String.valueOf(serials), points));
        }

        Long owners = enriched != null && enriched.ownerCountSameMark() != null
                ? enriched.ownerCountSameMark() : signals == null ? null : signals.ownerCountSameMark();
        if (owners == null) {
            missing.add(OWNER_COUNT);
        } else {
            int points = owners == 1 ? weights.ownerCount().one() : owners == 2 ? weights.ownerCount().two()
                    : owners <= 5 ? weights.ownerCount().few() : weights.ownerCount().many();
            contributions.add(new Contribution(OWNER_COUNT, String.valueOf(owners), points));
        }

        Boolean dictionary = enriched != null && enriched.dictionaryWord() != null
                ? enriched.dictionaryWord() : signals == null ? null : signals.dictionaryWord();
        if (dictionary == null) {
            missing.add(DICTIONARY_WORD);
        } else {
            int points = dictionary ? weights.dictionaryWord().word() : weights.dictionaryWord().notWord();
            contributions.add(new Contribution(DICTIONARY_WORD, String.valueOf(dictionary), points));
        }

        DistinctivenessSignals.MarkKind kind = signals == null ? null : signals.markKind();
        if (kind == null) {
            missing.add(MARK_KIND);
        } else {
            int points = switch (kind) {
                case STANDARD_CHARACTER -> weights.markKind().standardCharacter();
                case WORDS_WITH_DESIGN -> weights.markKind().wordsWithDesign();
                case OTHER -> weights.markKind().other();
            };
            contributions.add(new Contribution(MARK_KIND, kind.name(), points));
        }

        MarkStatus status = input.mark().status();
        if (status == null) {
            missing.add(STATUS);
        } else {
            int points = switch (status) {
                case REGISTERED -> weights.status().registered();
                case PENDING -> weights.status().pending();
                case EXPIRED, CANCELLED -> 0;
            };
            contributions.add(new Contribution(STATUS, status.name(), points));
        }

        String baseField = baseField(input.field());
        int fieldPoints = switch (baseField) {
            case "title" -> weights.field().title();
            case "brand", "shop_name" -> weights.field().brandOrShop();
            default -> weights.field().other();
        };
        contributions.add(new Contribution(FIELD, baseField, fieldPoints));

        if ("title".equals(baseField) && input.tokenFrom() == 0) {
            contributions.add(new Contribution(TITLE_START, "true", weights.titleStart()));
        }
        String span = input.normalizedField().text().substring(input.start(), input.end());
        if (allCaps(span)) {
            contributions.add(new Contribution(ALL_CAPS, "true", weights.allCaps()));
        }
        if (input.mark().tokenCount() >= 2) {
            contributions.add(new Contribution(MULTI_WORD, String.valueOf(input.mark().tokenCount()),
                    weights.multiWord()));
        }
        if (ruleset.noise().words().isEmpty()) {
            // without the loaded common-word list there is no way to tell a product or descriptive word
            missing.add(NOT_NEXT_TO_PRODUCT_WORD);
        } else if (!nextToProductWord(ruleset, input)) {
            contributions.add(new Contribution(NOT_NEXT_TO_PRODUCT_WORD, "true", weights.notNextToProductWord()));
        }
        String pattern = inspiredPattern(input.normalizedField().tokens(), input.tokenFrom(), input.tokenTo());
        if (pattern != null) {
            contributions.add(new Contribution(INSPIRED_STYLE_DUPE, pattern, weights.inspiredStyleDupe()));
        }
        if (input.mark().niceClasses().isEmpty() || input.productClasses() == null || input.productClasses().isEmpty()) {
            missing.add(GOODS_OVERLAP);
        } else if (input.mark().niceClasses().stream().anyMatch(input.productClasses()::contains)) {
            contributions.add(new Contribution(GOODS_OVERLAP, "true", weights.goodsOverlap()));
        }

        int score = contributions.stream().mapToInt(Contribution::points).sum();
        RiskScore.Level band = band(score);
        RiskScore.Level proposed;
        if ("brand".equals(baseField) || "shop_name".equals(baseField)) {
            // ADR-092 §8: the hard floor wins over the proposal — the scorer still computes the score, so the
            // shadow evidence shows what it would have proposed, but the proposed level never lowers the field
            proposed = RiskScore.Level.of(input.rulesetLevel());
        } else {
            proposed = RiskScore.Level.lower(band, RiskScore.Level.of(input.rulesetLevel()));
        }
        List<String> reasons = contributions.stream()
                .filter(contribution -> contribution.points() > 0)
                // a stable sort: equal points keep evaluation order, so the reasons are deterministic
                .sorted(java.util.Comparator.comparingInt(Contribution::points).reversed())
                .limit(3)
                .map(contribution -> contribution.name() + "=" + contribution.value() + " (+" + contribution.points() + ")")
                .toList();
        return new RiskScore(score, proposed, reasons, missing);
    }

    /** The band of a score, on the thresholds of the ruleset (ADR-092 §3). */
    public RiskScore.Level band(int score) {
        if (score >= config.thresholds().high()) {
            return RiskScore.Level.HIGH;
        }
        if (score >= config.thresholds().medium()) {
            return RiskScore.Level.MEDIUM;
        }
        if (score >= config.thresholds().low()) {
            return RiskScore.Level.LOW;
        }
        return RiskScore.Level.INFO;
    }

    /** The field without its item index: {@code tags[2]} is {@code tags}. */
    static String baseField(String field) {
        int bracket = field.indexOf('[');
        return bracket < 0 ? field : field.substring(0, bracket);
    }

    /** True when the span has a cased letter and every cased letter in it is upper case. */
    static boolean allCaps(String span) {
        boolean cased = false;
        for (int codePoint : span.codePoints().toArray()) {
            if (Character.isLowerCase(codePoint)) {
                return false;
            }
            if (Character.isUpperCase(codePoint)) {
                cased = true;
            }
        }
        return cased;
    }

    /**
     * True when a token next to the span is a product or descriptive word: in the loaded common-word list or one
     * of the ruleset's product type keys. "Next to" is the token right before or right after the span.
     */
    private boolean nextToProductWord(TrademarkRuleset ruleset, Input input) {
        Set<String> productWords = new HashSet<>(ruleset.noise().words());
        productWords.addAll(ruleset.productClasses().knownTypes());
        List<Token> tokens = input.normalizedField().tokens();
        if (input.tokenFrom() > 0 && productWords.contains(tokens.get(input.tokenFrom() - 1).text())) {
            return true;
        }
        return input.tokenTo() + 1 < tokens.size() && productWords.contains(tokens.get(input.tokenTo() + 1).text());
    }

    /**
     * The "inspired by / style / dupe" pattern around the span, or null: {@code inspired by} or {@code style of}
     * ending right before it, or {@code style} / {@code dupe(s)} starting right after it. The window is three
     * tokens either side; the tokens are the normalized (lower-case) forms the matcher itself uses.
     */
    static String inspiredPattern(List<Token> tokens, int from, int to) {
        List<String> before = new ArrayList<>();
        for (int i = Math.max(0, from - 3); i < from; i++) {
            before.add(tokens.get(i).text());
        }
        List<String> after = new ArrayList<>();
        for (int i = to + 1; i <= Math.min(tokens.size() - 1, to + 3); i++) {
            after.add(tokens.get(i).text());
        }
        if (endsWith(before, "inspired", "by")) {
            return "inspired by";
        }
        if (endsWith(before, "style", "of")) {
            return "style of";
        }
        if (!after.isEmpty() && "style".equals(after.get(0))) {
            return "style";
        }
        if (!after.isEmpty() && ("dupe".equals(after.get(0)) || "dupes".equals(after.get(0)))) {
            return after.get(0);
        }
        return null;
    }

    private static boolean endsWith(List<String> tokens, String... sequence) {
        if (tokens.size() < sequence.length) {
            return false;
        }
        for (int i = 0; i < sequence.length; i++) {
            if (!sequence[i].equals(tokens.get(tokens.size() - sequence.length + i))) {
                return false;
            }
        }
        return true;
    }

    private record Contribution(String name, String value, int points) {
    }
}
