package com.thanhdatpb.listingguard.trademark;

import com.thanhdatpb.listingguard.trademark.catalog.MarkBundleSignals;
import com.thanhdatpb.listingguard.trademark.catalog.RiskSignalLookup;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.Templates;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.rules.Candidate;
import com.thanhdatpb.listingguard.trademark.rules.AcrossPunctuation;
import com.thanhdatpb.listingguard.trademark.rules.CatalogCalibration;
import com.thanhdatpb.listingguard.trademark.rules.Precedence;
import com.thanhdatpb.listingguard.trademark.rules.ScanContext;
import com.thanhdatpb.listingguard.trademark.rules.SupplyNames;
import com.thanhdatpb.listingguard.trademark.rules.TrademarkRule;
import com.thanhdatpb.listingguard.trademark.rules.TrademarkRules;
import com.thanhdatpb.listingguard.trademark.rules.WatchlistMatcher;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
import com.thanhdatpb.listingguard.trademark.scoring.RiskScorer;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistMatch;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Scans a listing's text for possible trademark references (ADR-009). Deterministic and offline: it reads the
 * ruleset and one {@link TrademarkCatalog} version and nothing else. The result is a reference warning, never a legal
 * conclusion.
 *
 * <p>A rule that throws does not stop the others. It is reported in {@code failedRuleIds}, the result is
 * {@code INCOMPLETE}, the findings of the rules that succeeded are kept, and the risk level is at least the highest
 * established one or {@code UNKNOWN}, never {@code LOW}. A rule that reads the results of another rule (the color
 * rules read the catalog rules) is reported as failed too when that other rule failed, because its result would no
 * longer be trustworthy.
 *
 * <p>A client's watchlist (ADR-031) is matched in the same scan ({@link #scan(TrademarkCheckInput, Watchlist)}): its findings
 * have the rule id {@code watchlist_match}, are at least the watchlist's minimum level and win their span. A scanner built
 * {@link #withoutCatalog without a catalog} runs only the rules that need none; the others are reported in
 * {@code skippedRuleIds} and the result is {@code INCOMPLETE}.
 *
 * <p>A scanner is immutable and safe to share; the catalog it is built with must not change version.
 */
public final class TrademarkScanner {

    private static final Logger log = LoggerFactory.getLogger(TrademarkScanner.class);

    private final TrademarkRuleset ruleset;
    private final TrademarkCatalog catalog;
    private final String catalogVersion;
    private final TextNormalizer normalizer;
    private final List<TrademarkRule> rules;
    private final RiskSignalLookup signalLookup;
    private final boolean scorerEnabled;
    /** The words the served catalog makes ordinary (ADR-134), less every list's and every brand word; empty without them. */
    private final Set<String> catalogWords;
    /** The ruleset reads them and the catalog version has no count: nothing is ordinary because of the catalog. */
    private final boolean catalogWordsMissing;
    /** The same count at the limit of the list of ADR-138, with the words of every list; null without the list or without a count. */
    private final Set<String> manyMarks;
    /** The names of ADR-144 that say what the goods are, how they travel and where the shop is; null when the ruleset names no list of them. */
    private final SupplyNames supplyNames;

    public TrademarkScanner(TrademarkRuleset ruleset, TrademarkCatalog catalog) {
        this(ruleset, catalog, TrademarkRules.create(ruleset), RiskSignalLookup.EMPTY, false);
    }

    public TrademarkScanner(TrademarkRuleset ruleset, TrademarkCatalog catalog, RiskSignalLookup signalLookup,
                            boolean scorerEnabled) {
        this(ruleset, catalog, TrademarkRules.create(ruleset), signalLookup, scorerEnabled);
    }

    /** For tests that need a rule to fail. */
    TrademarkScanner(TrademarkRuleset ruleset, TrademarkCatalog catalog, List<TrademarkRule> rules) {
        this(ruleset, catalog, rules, RiskSignalLookup.EMPTY, false);
    }

    TrademarkScanner(TrademarkRuleset ruleset, TrademarkCatalog catalog, List<TrademarkRule> rules,
                     RiskSignalLookup signalLookup, boolean scorerEnabled) {
        this.ruleset = ruleset;
        this.catalog = catalog;
        this.catalogVersion = catalog == null ? null : catalog.version();
        this.normalizer = new TextNormalizer(ruleset.normalization());
        this.rules = List.copyOf(rules);
        this.signalLookup = signalLookup == null ? RiskSignalLookup.EMPTY : signalLookup;
        this.scorerEnabled = scorerEnabled;
        int minMarks = ruleset.ordinaryWords().commonInCatalogMinMarks();
        Optional<Set<String>> counted = catalog == null || minMarks == 0 ? Optional.empty() : catalog.commonMarkWords(minMarks);
        int everyday = everydayMinMarks();
        Optional<Set<String>> many = catalog == null || everyday == 0 ? Optional.empty() : everyday == minMarks ? counted : catalog.commonMarkWords(everyday);
        this.manyMarks = many.orElse(null);
        this.catalogWordsMissing = catalog != null && (minMarks > 0 && counted.isEmpty() || everyday > 0 && many.isEmpty());
        if (catalogWordsMissing) {
            log.warn("The words of catalog version {} were not counted: no word is ordinary because the catalog holds it often. "
                    + "Count them with `admin catalog word-counts` and restart", catalog.version());
        }
        this.catalogWords = counted.map(this::unlisted).orElse(Set.of());
        var famous = ruleset.famousName();
        this.supplyNames = famous == null || famous.places() == null || famous.places().supply() == null
                ? null : SupplyNames.load(famous.places().supply(), normalizer);
    }

    /** How many marks of several words make a word an everyday one for the list of ADR-138; 0 when the ruleset names none. */
    private int everydayMinMarks() {
        var famous = ruleset.famousName();
        return famous == null || famous.fame() == null ? 0 : famous.fame().minMarks();
    }

    /** Without the words of the rules' own lists and of the brand words (ADR-134): a name of a list is never ordinary because a catalog holds it often. */
    private Set<String> unlisted(Set<String> words) {
        Set<String> common = new HashSet<>(words);
        rules.forEach(rule -> common.removeAll(rule.listWords()));
        ruleset.ordinaryWords().brandWords().forEach(brand -> common.removeAll(List.of(brand.split(" "))));
        return Set.copyOf(common);
    }

    /** Whether the ruleset reads the words of the catalog and this catalog version has not counted them (ADR-134). */
    public boolean catalogWordsMissing() {
        return catalogWordsMissing;
    }

    /**
     * A scanner for a deployment that serves no catalog (ADR-031): the catalog rules and the rules that read them do not run
     * and are reported as skipped, so every result is {@code INCOMPLETE} and never {@code LOW}.
     */
    public static TrademarkScanner withoutCatalog(TrademarkRuleset ruleset) {
        return new TrademarkScanner(ruleset, null, TrademarkRules.create(ruleset));
    }

    public static TrademarkScanner withoutCatalog(TrademarkRuleset ruleset, RiskSignalLookup signalLookup,
                                                  boolean scorerEnabled) {
        return new TrademarkScanner(ruleset, null, TrademarkRules.create(ruleset), signalLookup, scorerEnabled);
    }

    public DataVersions dataVersions() {
        if (!scorerActive()) {
            return null;
        }
        return new DataVersions(catalogVersion, signalLookup.bundleVersion(), ruleset.riskScorer().version());
    }

    public TrademarkRuleset ruleset() {
        return ruleset;
    }

    /** Whether this scanner reads a catalog. */
    public boolean hasCatalog() {
        return catalog != null;
    }

    /**
     * The catalog this scanner reads, or null for a scanner {@link #withoutCatalog built without one} (ADR-031). For callers that
     * explain a result after the scan (the backtest of ADR-032 asks it whether a labelled mark is in the catalog at all); asking it
     * never changes what {@link #scan} finds.
     */
    public TrademarkCatalog catalog() {
        return catalog;
    }

    /** The fingerprint of this scanner's ruleset and algorithms plus the components only the caller knows. */
    public AnalysisFingerprint fingerprint(Map<String, String> externalComponents) {
        if (catalog != null && (ruleset.ordinaryWords().commonInCatalogMinMarks() > 0 || everydayMinMarks() > 0)) {
            externalComponents = new HashMap<>(externalComponents);
            externalComponents.put("catalog_common_words", catalogWordsMissing ? "not_counted" : "counted");
        }
        AlgorithmVersions versions = scorerActive()
                ? AlgorithmVersions.CURRENT.withRiskScorer(ruleset.riskScorer().version())
                : AlgorithmVersions.CURRENT;
        return AnalysisFingerprint.of(ruleset, versions, externalComponents);
    }

    public boolean scorerActive() {
        return scorerEnabled && ruleset.riskScorer() != null;
    }

    /**
     * @throws com.thanhdatpb.listingguard.trademark.config.UnknownProductTypeException if the input names a product type
     *         the ruleset does not declare. This is the caller's mistake and is raised before any work: the scan is
     *         never run without the product type it was asked for, and it is never reported as {@code INCOMPLETE}.
     */
    public TrademarkResult scan(TrademarkCheckInput input) {
        return scan(input, Watchlist.EMPTY);
    }

    /**
     * The scan with a client's watchlist. With {@link Watchlist#EMPTY} it is exactly {@link #scan(TrademarkCheckInput)}.
     *
     * @throws com.thanhdatpb.listingguard.trademark.config.UnknownProductTypeException as {@link #scan(TrademarkCheckInput)}
     */
    public TrademarkResult scan(TrademarkCheckInput input, Watchlist watchlist) {
        return scan(input, watchlist, (ListingClasses) null);
    }

    /**
     * A scan of a stored listing whose Nice classes the caller determined (ADR-082). They count only with a ruleset that
     * has a {@code noise_reduction} section and an input that names no product type.
     *
     * @param listing null when the classes are not determined: then nothing is lowered for want of them
     */
    public TrademarkResult scan(TrademarkCheckInput input, Watchlist watchlist, ListingClasses listing) {
        return scan(input, watchlist, listing, List.of());
    }

    /**
     * {@link #scan(TrademarkCheckInput, Watchlist, ListingClasses)} of the fields of a listing that has a text beside them, printed on the product (ADR-129).
     *
     * @param beside what {@link #cuesIn} found in that text. The caller names it in the {@link #fingerprint}, because it can change a finding
     */
    public TrademarkResult scan(TrademarkCheckInput input, Watchlist watchlist, ListingClasses listing, Collection<String> beside) {
        return scan(CanonicalInput.of(input), watchlist, catalog,
                context -> WatchlistMatcher.candidates(context, watchlist, normalizer), listing, false, beside);
    }

    /**
     * The words of a text that can say whose name one in another text of the same listing is, as the scanner's lists write them and sorted (ADR-129): nothing else
     * of the text can change the scan of the other one. Empty with a ruleset that does not read cues from all texts, and for a null text.
     */
    public SortedSet<String> cuesIn(String text) {
        SortedSet<String> cues = new TreeSet<>();
        if (text != null) {
            List<List<String>> tokens = List.of(normalizer.tokenTexts(text));
            rules.forEach(rule -> cues.addAll(rule.cuesIn(tokens)));
        }
        return cues;
    }

    /**
     * A scan of text printed on the product (ADR-114), typed by the seller or read from a picture: with a ruleset that has the section
     * {@code printed_text} one ordinary English word that equals a mark is lowered from HIGH to MEDIUM. With any other ruleset it is exactly
     * {@link #scan(TrademarkCheckInput, Watchlist)}. Without Nice classes of the listing or design (the method below) nothing else lowers a finding.
     */
    public TrademarkResult scanPrinted(TrademarkCheckInput input, Watchlist watchlist) {
        return scanPrinted(input, watchlist, List.of());
    }

    /**
     * {@link #scanPrinted(TrademarkCheckInput, Watchlist)} of a text that belongs to a listing or a design with more texts (ADR-122).
     *
     * @param beside the other texts; they are not scanned, but the word that says whose phrase it is may stand in one of them
     */
    public TrademarkResult scanPrinted(TrademarkCheckInput input, Watchlist watchlist, Collection<String> beside) {
        return scanPrinted(input, watchlist, null, beside);
    }

    /**
     * {@link #scanPrinted(TrademarkCheckInput, Watchlist, Collection)} with the Nice classes of the listing the text is printed for, or of the product a design
     * names (ADR-134). They count only with a ruleset that says so ({@code noise_reduction.classes_on_printed_text}).
     *
     * @param listing null when the classes are not determined
     */
    public TrademarkResult scanPrinted(TrademarkCheckInput input, Watchlist watchlist, ListingClasses listing, Collection<String> beside) {
        if (input.productType() != null && !input.productType().isBlank()) {
            throw new IllegalArgumentException("Printed text names no product type");
        }
        return scan(CanonicalInput.of(input), watchlist, catalog, context -> WatchlistMatcher.candidates(context, watchlist, normalizer),
                ruleset.noise().hints().printedText() ? listing : null, true, beside);
    }

    /** Applies the same rule pipeline with a request-scoped catalog lookup. */
    TrademarkResult scan(CanonicalInput canonical, Watchlist watchlist, TrademarkCatalog lookup,
                         Function<ScanContext, List<Candidate>> watchlistCandidates) {
        return scan(canonical, watchlist, lookup, watchlistCandidates, null, false, List.of());
    }

    private TrademarkResult scan(CanonicalInput canonical, Watchlist watchlist, TrademarkCatalog lookup,
                                 Function<ScanContext, List<Candidate>> watchlistCandidates, ListingClasses listing,
                                 boolean printed, Collection<String> beside) {
        String productType = canonical.productType();
        Set<Integer> productClasses = productType == null ? null : ruleset.productClasses().classesOf(productType);
        Set<String> failed = new LinkedHashSet<>();
        Set<String> skipped = new LinkedHashSet<>();
        List<Candidate> candidates = new ArrayList<>();
        List<String> fieldOrder = new ArrayList<>();
        ScanContext context = null;
        try {
            context = ScanContext.create(ruleset, lookup, normalizer, canonical, productType, productClasses, listing,
                    watched(watchlist), printed, beside, catalogWords, manyMarks);
            context.fields().forEach(field -> fieldOrder.add(field.name()));
        } catch (RuntimeException e) {
            log.error("Trademark scan could not normalize the input; every rule is reported as failed", e);
            rules.forEach(rule -> failed.add(rule.id()));
            if (!watchlist.isEmpty()) {
                failed.add(RuleIds.WATCHLIST_MATCH);
            }
        }

        if (context != null) {
            for (TrademarkRule rule : rules) {
                List<String> needed = RuleIds.REQUIRES.getOrDefault(rule.id(), List.of());
                if (catalog == null && (RuleIds.CATALOG.contains(rule.id()) || needed.stream().anyMatch(skipped::contains))) {
                    // no catalog is served: the rule cannot run, which is not a failure but leaves the result incomplete
                    skipped.add(rule.id());
                    continue;
                }
                if (needed.stream().anyMatch(failed::contains)) {
                    log.warn("Trademark rule '{}' is reported as failed because a rule it reads failed", rule.id());
                    failed.add(rule.id());
                    continue;
                }
                try {
                    candidates = rule.apply(context, candidates);
                } catch (RuntimeException e) {
                    log.error("Trademark rule '{}' failed on ruleset {}; keeping the other rules' findings",
                            rule.id(), ruleset.version(), e);
                    failed.add(rule.id());
                }
            }
            // ADR-144: before the watched marks join, which are never lowered
            var famous = ruleset.famousName();
            if (famous != null && famous.places() != null) {
                candidates = AcrossPunctuation.apply(context, candidates, famous.places().acrossNote());
            }
            if (supplyNames != null) {
                candidates = supplyNames.apply(context, candidates);
            }
            if (!watchlist.isEmpty()) {
                try {
                    candidates.addAll(watchlistCandidates.apply(context));
                    candidates = WatchlistMatcher.raise(candidates);
                } catch (RuntimeException e) {
                    log.error("The watchlist rule failed on ruleset {}; keeping the other rules' findings", ruleset.version(), e);
                    failed.add(RuleIds.WATCHLIST_MATCH);
                    candidates = candidates.stream().filter(c -> !RuleIds.WATCHLIST_MATCH.equals(c.ruleId())).toList();
                }
            }
        }

        List<TrademarkFinding> findings = new ArrayList<>();
        if (context != null) {
            CatalogCalibration calibration = ruleset.calibration() == null ? null : new CatalogCalibration(context);
            if (calibration != null && catalog != null && !catalog.mayHaveDistinctiveness()) {
                skipped.add(CatalogCalibration.SKIPPED_ID);
            }
            List<Candidate> resolved = Precedence.resolve(ruleset, candidates, fieldOrder);
            Map<String, MarkBundleSignals> bundleSignals = Map.of();
            RiskScorer scorer = null;
            if (scorerActive()) {
                scorer = new RiskScorer(ruleset.riskScorer(), catalogVersion, signalLookup.bundleVersion());
                Set<String> keys = new LinkedHashSet<>();
                for (Candidate candidate : resolved) {
                    if (candidate.catalogMark() != null) {
                        keys.add(candidate.catalogMark().normalized());
                    } else if (candidate.normalizedToken() != null && !candidate.normalizedToken().isEmpty()) {
                        keys.add(candidate.normalizedToken());
                    }
                }
                if (!keys.isEmpty()) {
                    bundleSignals = signalLookup.findSignals(keys);
                }
            }
            for (Candidate candidate : resolved) {
                if (calibration != null) {
                    if (CatalogCalibration.missingTier(candidate)) {
                        skipped.add(CatalogCalibration.SKIPPED_ID);
                    }
                    candidate = calibration.apply(candidate);
                }
                findings.add(finding(context, candidate, watchlist.settings(), scorer, bundleSignals));
            }
        }
        Completeness completeness = failed.isEmpty() && skipped.isEmpty() ? Completeness.COMPLETE : Completeness.INCOMPLETE;
        return new TrademarkResult(canonical.hash(), ruleset.version(), catalogVersion,
                riskLevel(findings, completeness), completeness, findings, List.copyOf(failed), ruleset.disclaimer(),
                List.copyOf(skipped), ruleset.calibration() != null);
    }

    /** The match forms of every watched mark and alias; only needed where a common word could be lowered. */
    private Set<String> watched(Watchlist watchlist) {
        if (!ruleset.noise().declared() || watchlist.isEmpty()) {
            return Set.of();
        }
        Set<String> forms = new LinkedHashSet<>();
        watchlist.entries().forEach(entry -> {
            forms.add(normalizer.normalizeMark(entry.mark()));
            entry.aliases().forEach(alias -> forms.add(normalizer.normalizeMark(alias)));
        });
        forms.remove("");
        return forms;
    }

    private TrademarkFinding finding(ScanContext context, Candidate candidate, WatchlistSettings settings,
                                     RiskScorer scorer, Map<String, MarkBundleSignals> bundleSignals) {
        NormalizedField field = context.field(candidate.field());
        if (candidate.watchlist() != null) {
            return watchlistFinding(context, field, candidate, settings, scorer != null);
        }
        String message = Templates.fill(messageTemplate(candidate, true), candidate.placeholders());
        if (candidate.insideColorPhrase()) {
            message = message + " " + ruleset.colorContainsMark().note();
        }
        // a lowered level always says why, with the level the rule assigned
        for (RiskAdjustment adjustment : candidate.riskAdjustments()) {
            message = message + " " + adjustment.note();
        }
        String suggestion = Templates.fill(messageTemplate(candidate, false), candidate.placeholders());
        var mark = candidate.catalogMark();
        Long ownerCount = ruleset.calibration() == null || mark == null || mark.distinctiveness() == null
                ? null : mark.distinctiveness().ownerCountSameMark();
        Integer riskScore = null;
        ProposedRiskLevel proposedLevel = null;
        List<RiskReason> reasons = null;
        String floorReason = null;
        DataVersions dataVersions = null;
        if (scorer != null && mark != null) {
            MarkBundleSignals signals = bundleSignals.get(mark.normalized());
            RiskScorer.Outcome outcome = scorer.score(context, candidate, signals);
            riskScore = outcome.riskScore();
            proposedLevel = outcome.proposedRiskLevel();
            reasons = outcome.reasons();
            floorReason = outcome.floorReason();
            dataVersions = outcome.dataVersions();
        }
        Evidence evidence = new Evidence(candidate.field(), candidate.start(), candidate.end(),
                context.snippet(field, candidate.start(), candidate.end()), candidate.normalizedToken(),
                candidate.mark(), candidate.type(), candidate.score(), catalogVersion, candidate.ruleId(),
                candidate.insideColorPhrase(), candidate.otherRuleIds(), candidate.sourceIds(),
                candidate.riskAdjustments(), ruleset.sourceLinks().resolve(candidate.sourceIds()), null, ownerCount,
                riskScore, proposedLevel, reasons, floorReason, dataVersions);
        return new TrademarkFinding(candidate.ruleId(), candidate.risk(), message, suggestion, evidence);
    }

    /** A finding of the client's watchlist: its message names the entry, the alias that matched and the entry's note. */
    private TrademarkFinding watchlistFinding(ScanContext context, NormalizedField field, Candidate candidate,
                                              WatchlistSettings settings, boolean shadowScorer) {
        WatchlistMatch match = candidate.watchlist();
        String message = Templates.fill(settings.message(), candidate.placeholders());
        if (match.matchedAlias() != null) {
            message = message + " " + Templates.fill(settings.aliasNote(), candidate.placeholders());
        }
        if (match.note() != null && !match.note().isBlank()) {
            message = message + " " + Templates.fill(settings.reasonNote(), candidate.placeholders());
        }
        String suggestion = Templates.fill(settings.suggestion(), candidate.placeholders());
        Integer riskScore = shadowScorer ? 100 : null;
        ProposedRiskLevel proposedLevel = shadowScorer ? ProposedRiskLevel.fromRiskLevel(candidate.risk()) : null;
        List<RiskReason> reasons = shadowScorer
                ? List.of(new RiskReason("WATCHLIST_MATCH", Map.of(), "trademark.reason.watchlist_match", 100))
                : null;
        String floorReason = shadowScorer ? "WATCHLIST" : null;
        DataVersions dataVersions = shadowScorer
                ? new DataVersions(catalogVersion, signalLookup.bundleVersion(), ruleset.riskScorer().version())
                : null;
        Evidence evidence = new Evidence(candidate.field(), candidate.start(), candidate.end(),
                context.snippet(field, candidate.start(), candidate.end()), candidate.normalizedToken(),
                candidate.mark(), candidate.type(), candidate.score(), catalogVersion, candidate.ruleId(),
                candidate.insideColorPhrase(), candidate.otherRuleIds(), candidate.sourceIds(), List.of(),
                ruleset.sourceLinks().resolve(candidate.sourceIds()), match, null,
                riskScore, proposedLevel, reasons, floorReason, dataVersions);
        return new TrademarkFinding(candidate.ruleId(), candidate.risk(), message, suggestion, evidence);
    }

    private String messageTemplate(Candidate candidate, boolean message) {
        String ruleId = candidate.ruleId();
        return switch (ruleId) {
            case RuleIds.FAMOUS_NAME -> {
                // the lists say different things of a name, so each group has its own sentence
                var text = ruleset.famousName().of(FamousNames.Group.valueOf(candidate.placeholders().get("group")));
                String instead = candidate.placeholders().get("instead");
                yield message ? text.message()
                        : instead.isEmpty() || ruleset.famousName().instead() == null ? text.suggestion() : text.suggestion() + " " + ruleset.famousName().instead();
            }
            case RuleIds.GEO_SPORT_COMBINATION ->
                    message ? ruleset.geoSport().message() : ruleset.geoSport().suggestion();
            case RuleIds.PURE_COLOR_DESCRIPTION ->
                    message ? ruleset.pureColor().message() : ruleset.pureColor().suggestion();
            default -> message ? ruleset.catalogRule(ruleId).message() : ruleset.catalogRule(ruleId).suggestion();
        };
    }

    /**
     * The highest finding level, LOW for a complete scan with no findings. When the scan is incomplete the level is
     * kept only if it is MEDIUM or HIGH; otherwise the risk is not determined and the level is UNKNOWN.
     */
    static RiskLevel riskLevel(List<TrademarkFinding> findings, Completeness completeness) {
        RiskLevel highest = RiskLevel.highest(findings.stream().map(TrademarkFinding::risk).toList());
        if (completeness == Completeness.COMPLETE) {
            return highest == null ? RiskLevel.LOW : highest;
        }
        return highest != null && highest != RiskLevel.LOW ? highest : RiskLevel.UNKNOWN;
    }
}
