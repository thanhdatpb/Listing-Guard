package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.DataVersions;
import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.ProposedRiskLevel;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.RiskReason;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.DistinctivenessSignals;
import com.thanhdatpb.listingguard.trademark.catalog.MarkBundleSignals;
import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import com.thanhdatpb.listingguard.trademark.rules.Candidate;
import com.thanhdatpb.listingguard.trademark.rules.ScanContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure deterministic shadow risk scorer (ADR-092 section 3, {@code risk-scorer-0}).
 *
 * <p>Combines offline catalog/bundle features with scan-time listing usage features using weights and thresholds from
 * {@link TrademarkRuleset.RiskScorerConfig}. Missing data contributes 0 and never inflates risk. Proposed level is
 * capped at {@code min(ruleset level, threshold level)}; hard floors ({@code WATCHLIST}, {@code PROTECTED_FIELD},
 * {@code FAMOUS_ENTITY}) are recorded in {@code floorReason} for shadow audit without mutating reported {@link RiskLevel}.
 */
public final class RiskScorer {

    private static final int MAX_REASONS = 3;
    private static final int CROWDED_SERIAL_MIN = 10;
    private static final int CROWDED_OWNER_MIN = 5;
    private static final double HIGH_ZIPF_MIN = 4.5;
    private static final int LARGE_PORTFOLIO_MIN = 20;

    private static final Set<String> PROTECTED_FIELDS = Set.of("brand", "shop_name");
    private static final Set<String> INSPIRED_MODIFIERS = Set.of(
            "inspired", "style", "dupe", "lookalike", "replica", "tribute", "vibe", "aesthetic");
    private static final Set<String> POD_PRODUCT_WORDS = Set.of(
            "shirt", "shirts", "tee", "tees", "tshirt", "tshirts", "hoodie", "hoodies",
            "sweatshirt", "sweatshirts", "mug", "mugs", "cup", "cups", "tumbler", "tumblers",
            "bottle", "bottles", "poster", "posters", "print", "prints", "sticker", "stickers",
            "case", "cases", "pillow", "pillows", "blanket", "blankets", "towel", "towels",
            "hat", "hats", "cap", "caps", "bag", "bags", "tote", "totes", "gift", "gifts",
            "apparel", "clothing", "decor", "art", "artwork", "design", "designs");

    public record Outcome(
            int riskScore,
            ProposedRiskLevel proposedRiskLevel,
            List<RiskReason> reasons,
            String floorReason,
            DataVersions dataVersions) {
    }

    private final TrademarkRuleset.RiskScorerConfig config;
    private final String catalogVersion;
    private final String bundleVersion;

    public RiskScorer(TrademarkRuleset.RiskScorerConfig config, String catalogVersion, String bundleVersion) {
        this.config = config;
        this.catalogVersion = catalogVersion;
        this.bundleVersion = bundleVersion;
    }

    public Outcome score(ScanContext context, Candidate candidate, MarkBundleSignals bundleSignals) {
        int raw = config.baseScore();
        List<RiskReason> contributions = new ArrayList<>();

        String rootField = rootField(candidate.field());
        NormalizedField field = context.field(candidate.field());

        String floorReason = null;
        if (candidate.watchlist() != null) {
            floorReason = "WATCHLIST";
        } else if (PROTECTED_FIELDS.contains(rootField)) {
            floorReason = "PROTECTED_FIELD";
        } else if (bundleSignals != null && bundleSignals.famousEntity() != null) {
            floorReason = "FAMOUS_ENTITY:" + bundleSignals.famousEntity().wikidataId();
        }

        // --- 1. Use in listing (scan-time features) ---
        if (PROTECTED_FIELDS.contains(rootField)) {
            raw += add(contributions, "FIELD_BRAND_OR_SHOP", Map.of("field", rootField), "field_brand_or_shop");
        }
        if ("title".equals(rootField) && candidate.tokenFrom() == 0) {
            raw += add(contributions, "TITLE_START", Map.of("field", "title"), "title_start");
        }
        if (isAllCaps(field.text(), candidate.start(), candidate.end())) {
            raw += add(contributions, "ALL_CAPS_USE", Map.of("field", rootField), "all_caps_use");
        }
        if (candidate.type() == MatchType.PHRASE && (candidate.tokenTo() - candidate.tokenFrom() + 1) >= 2) {
            int words = candidate.tokenTo() - candidate.tokenFrom() + 1;
            raw += add(contributions, "MULTI_WORD_PHRASE", Map.of("words", String.valueOf(words)), "multi_word_phrase");
        }
        if (isInspiredContext(field.tokens(), candidate.tokenFrom(), candidate.tokenTo())) {
            raw += add(contributions, "INSPIRED_PATTERN", Map.of("field", rootField), "inspired_pattern");
        }
        if (isAdjacentProductOrDescriptor(context.ruleset(), field.tokens(), candidate.tokenFrom(), candidate.tokenTo())) {
            raw += add(contributions, "NEXT_TO_PRODUCT_WORD", Map.of("field", rootField), "next_to_product_word");
        }

        // --- 2. Catalog mark properties (status, drawing, register, goods Nice classes, distinctiveness) ---
        CatalogMark mark = candidate.catalogMark();
        if (mark != null) {
            if (mark.status() == MarkStatus.REGISTERED) {
                raw += add(contributions, "STATUS_REGISTERED", Map.of("status", "REGISTERED"), "status_registered");
            } else if (mark.status() == MarkStatus.PENDING) {
                raw += add(contributions, "STATUS_PENDING", Map.of("status", "PENDING"), "status_pending");
            }

            Set<Integer> listingClasses = context.productClasses();
            if (listingClasses != null && !listingClasses.isEmpty() && !mark.niceClasses().isEmpty()) {
                boolean overlap = mark.niceClasses().stream().anyMatch(listingClasses::contains);
                if (overlap) {
                    raw += add(contributions, "NICE_CLASS_OVERLAP",
                            Map.of("classes", mark.niceClasses().toString()), "nice_class_overlap");
                } else {
                    raw += add(contributions, "NICE_CLASS_MISMATCH",
                            Map.of("mark_classes", mark.niceClasses().toString(),
                                    "listing_classes", listingClasses.toString()),
                            "nice_class_mismatch");
                }
            }

            raw += scoreDistinctivenessAndBundle(candidate, mark, bundleSignals, contributions);
        } else if (bundleSignals != null && bundleSignals.famousEntity() != null) {
            raw += add(contributions, "FAMOUS_ENTITY_MATCH",
                    Map.of("wikidata_id", bundleSignals.famousEntity().wikidataId(),
                            "kind", bundleSignals.famousEntity().kind().name()),
                    "famous_entity_match");
        }

        int clamped = Math.max(0, Math.min(100, raw));
        ProposedRiskLevel thresholdLevel = thresholdLevel(clamped);
        ProposedRiskLevel proposed;
        if (candidate.watchlist() != null || PROTECTED_FIELDS.contains(rootField)) {
            proposed = ProposedRiskLevel.fromRiskLevel(candidate.risk());
        } else {
            // ADR-092 section 3: v0 only lowers, never raises above the ruleset level.
            proposed = ProposedRiskLevel.min(ProposedRiskLevel.fromRiskLevel(candidate.risk()), thresholdLevel);
        }

        List<RiskReason> top = contributions.stream()
                .filter(r -> r.delta() != 0)
                .sorted(Comparator.comparingInt((RiskReason r) -> Math.abs(r.delta())).reversed()
                        .thenComparing(RiskReason::code))
                .limit(MAX_REASONS)
                .toList();

        return new Outcome(
                clamped,
                proposed,
                top,
                floorReason,
                new DataVersions(catalogVersion, bundleVersion, config.version()));
    }

    private int scoreDistinctivenessAndBundle(
            Candidate candidate,
            CatalogMark mark,
            MarkBundleSignals bundle,
            List<RiskReason> contributions) {
        int delta = 0;
        DistinctivenessSignals ds = mark.distinctiveness();

        Integer serialCount = bundle != null && bundle.liveSerialCount() != null
                ? bundle.liveSerialCount()
                : (ds != null && ds.sameMarkCount() != null ? ds.sameMarkCount().intValue() : null);
        if (serialCount != null && serialCount >= CROWDED_SERIAL_MIN) {
            delta += add(contributions, "SERIAL_COUNT_CROWDED",
                    Map.of("count", String.valueOf(serialCount)), "serial_count_crowded");
        }

        Integer ownerCount = bundle != null && bundle.distinctOwnerCount() != null
                ? bundle.distinctOwnerCount()
                : (ds != null && ds.ownerCountSameMark() != null ? ds.ownerCountSameMark().intValue() : null);
        if (ownerCount != null && ownerCount >= CROWDED_OWNER_MIN) {
            delta += add(contributions, "OWNER_COUNT_CROWDED",
                    Map.of("count", String.valueOf(ownerCount)), "owner_count_crowded");
        }

        Boolean dictionaryWord = bundle != null && bundle.dictionaryWord() != null
                ? bundle.dictionaryWord()
                : (ds != null ? ds.dictionaryWord() : null);
        if (Boolean.TRUE.equals(dictionaryWord)) {
            delta += add(contributions, "DICTIONARY_WORD", Map.of(), "dictionary_word");
        }

        if (bundle != null && bundle.wordZipf() != null && bundle.wordZipf() >= HIGH_ZIPF_MIN) {
            delta += add(contributions, "HIGH_FREQUENCY_ZIPF",
                    Map.of("zipf", String.format(Locale.ROOT, "%.2f", bundle.wordZipf())),
                    "high_frequency_zipf");
        }

        if (bundle != null && !bundle.disclaimedTokens().isEmpty()
                && bundle.disclaimedTokens().contains(candidate.normalizedToken())) {
            delta += add(contributions, "DISCLAIMED_WORD", Map.of(), "disclaimed_word");
        }

        MarkRegister reg = mark.register() != null ? mark.register() : (bundle != null ? bundle.register() : null);
        if (reg == MarkRegister.SUPPLEMENTAL) {
            delta += add(contributions, "SUPPLEMENTAL_REGISTER",
                    Map.of("register", "SUPPLEMENTAL"), "supplemental_register");
        }

        Integer drawingCode = mark.drawingCode() != null ? mark.drawingCode()
                : (bundle != null ? bundle.drawingCode() : null);
        boolean isDesignOrOther = (drawingCode != null && drawingCode != 4)
                || (drawingCode == null && ds != null && ds.markKind() != null
                && ds.markKind() != DistinctivenessSignals.MarkKind.STANDARD_CHARACTER);
        if (isDesignOrOther) {
            delta += add(contributions, "DESIGN_OR_OTHER_MARK", Map.of(), "design_or_other_mark");
        }

        if (bundle != null && bundle.maxOwnerPortfolioSize() != null
                && bundle.maxOwnerPortfolioSize() >= LARGE_PORTFOLIO_MIN) {
            delta += add(contributions, "OWNER_PORTFOLIO_LARGE",
                    Map.of("size", String.valueOf(bundle.maxOwnerPortfolioSize())), "owner_portfolio_large");
        }

        if (bundle != null && bundle.famousEntity() != null) {
            delta += add(contributions, "FAMOUS_ENTITY_MATCH",
                    Map.of("wikidata_id", bundle.famousEntity().wikidataId(),
                            "kind", bundle.famousEntity().kind().name()),
                    "famous_entity_match");
        }
        return delta;
    }

    private int add(List<RiskReason> list, String code, Map<String, String> params, String weightKey) {
        int w = config.weight(weightKey);
        if (w != 0) {
            list.add(new RiskReason(code, params, "trademark.reason." + weightKey, w));
        }
        return w;
    }

    private ProposedRiskLevel thresholdLevel(int score) {
        if (score >= config.highMin()) {
            return ProposedRiskLevel.HIGH;
        }
        if (score >= config.mediumMin()) {
            return ProposedRiskLevel.MEDIUM;
        }
        if (score >= config.lowMin()) {
            return ProposedRiskLevel.LOW;
        }
        return ProposedRiskLevel.INFO;
    }

    private static String rootField(String field) {
        int bracket = field.indexOf('[');
        return bracket >= 0 ? field.substring(0, bracket) : field;
    }

    private static boolean isAllCaps(String fieldText, int start, int end) {
        if (fieldText == null || start < 0 || end > fieldText.length() || start >= end) {
            return false;
        }
        int letters = 0;
        for (int i = start; i < end; ) {
            int cp = fieldText.codePointAt(i);
            if (Character.isLetter(cp)) {
                if (!Character.isUpperCase(cp)) {
                    return false;
                }
                letters++;
            }
            i += Character.charCount(cp);
        }
        return letters >= 2;
    }

    private static boolean isInspiredContext(List<Token> tokens, int from, int to) {
        if (from < 0 || to < from || to >= tokens.size()) {
            return false;
        }
        if (from >= 2 && "inspired".equals(tokens.get(from - 2).text()) && "by".equals(tokens.get(from - 1).text())) {
            return true;
        }
        if (from >= 1 && ("like".equals(tokens.get(from - 1).text())
                || INSPIRED_MODIFIERS.contains(tokens.get(from - 1).text()))) {
            return true;
        }
        if (to + 1 < tokens.size() && INSPIRED_MODIFIERS.contains(tokens.get(to + 1).text())) {
            return true;
        }
        return to + 2 < tokens.size() && "inspired".equals(tokens.get(to + 1).text())
                && "by".equals(tokens.get(to + 2).text());
    }

    private static boolean isAdjacentProductOrDescriptor(
            TrademarkRuleset ruleset, List<Token> tokens, int from, int to) {
        if (from < 0 || to < from || to >= tokens.size()) {
            return false;
        }
        if (from >= 1 && isDescriptorToken(ruleset, tokens.get(from - 1).text())) {
            return true;
        }
        return to + 1 < tokens.size() && isDescriptorToken(ruleset, tokens.get(to + 1).text());
    }

    private static boolean isDescriptorToken(TrademarkRuleset ruleset, String token) {
        return POD_PRODUCT_WORDS.contains(token)
                || ruleset.lexicon().colorWords().contains(token)
                || ruleset.lexicon().patternWords().contains(token);
    }
}
