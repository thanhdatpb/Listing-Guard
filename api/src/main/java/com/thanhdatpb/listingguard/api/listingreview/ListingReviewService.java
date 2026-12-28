package com.thanhdatpb.listingguard.api.listingreview;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.check.CheckResult;
import com.thanhdatpb.listingguard.api.check.CheckService;
import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.Cause;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.FeedbackAddress;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.Level;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.NotChecked;
import com.thanhdatpb.listingguard.api.plan.Pack;
import com.thanhdatpb.listingguard.api.trademark.CatalogDates;
import com.thanhdatpb.listingguard.api.trademark.MarkOwners;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
import com.thanhdatpb.listingguard.core.finding.Severity;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.FindingSource;
import com.thanhdatpb.listingguard.trademark.ListingClasses;
import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkFinding;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * A short review of one listing (ADR-145): the listing rules, the trademark check and, for the words printed on the product, the
 * printed-text check, as the existing services run them. Nothing here decides a level: each cause has the level of its finding,
 * and the review has the level of its worst cause. A review that could not run a check in full is never "Ổn".
 */
@Service
public class ListingReviewService {

    static final int MAX_CAUSES = 5;
    private static final int MAX_WORDS = 80;
    private static final List<String> FIELDS = List.of("title", "tags", "bullet_points", "description", "search_terms", "brand", "printed_text");
    private static final Map<String, List<String>> FIELDS_OF = Map.of(
            "ETSY", List.of("title", "tags", "description"),
            "AMAZON", List.of("title", "bullet_points", "description", "search_terms", "brand"));
    private static final Set<MatchType> SIMILAR = Set.of(MatchType.FUZZY, MatchType.SOUND_ALIKE, MatchType.WORD_ORDER_VARIANT);
    private static final Pattern SERIAL = Pattern.compile("uspto:([0-9]{8})");

    private final CheckService checks;
    private final TrademarkCheckService trademarks;
    private final TrademarkRulesets rulesets;
    private final NormalizerRegistry normalizers;
    private final CatalogDates dates;
    private final MarkOwners owners;
    private final ReviewSentences sentences;
    private final ReviewLog log;
    private final ContextIntelligence intelligence;
    private final ReviewContextEvidence contextEvidence;

    public ListingReviewService(CheckService checks, TrademarkCheckService trademarks, TrademarkRulesets rulesets, NormalizerRegistry normalizers,
                                CatalogDates dates, MarkOwners owners, ReviewSentences sentences, ReviewLog log,
                                ContextIntelligence intelligence, ReviewContextEvidence contextEvidence) {
        this.checks = checks;
        this.trademarks = trademarks;
        this.rulesets = rulesets;
        this.normalizers = normalizers;
        this.dates = dates;
        this.owners = owners;
        this.sentences = sentences;
        this.log = log;
        this.intelligence = intelligence;
        this.contextEvidence = contextEvidence;
    }

    /** A cause before its owner is looked up: {@code address} is null for a printed-text one, which {@link ReviewLog} keeps. */
    private record Found(Level level, String field, String words, String mark, String serial, String why, String fix, FeedbackAddress address,
                         ReviewLog.PrintedCause printed, ReviewContextEvidence.Candidate evidence) {
    }

    public ListingReviewResponse review(UUID clientId, String caller, ListingReviewRequest request, Locale locale) {
        // an unknown marketplace is refused before anything runs or is counted
        String marketplace = normalizers.get(request.marketplace().strip()).marketplace().toUpperCase(Locale.ROOT);
        Map<String, List<String>> given = given(request);
        List<String> applicable = FIELDS_OF.getOrDefault(marketplace, FIELDS);
        List<NotChecked> notChecked = new ArrayList<>();
        for (String field : FIELDS) {
            boolean applies = applicable.contains(field) || field.equals("printed_text");
            if (applies && !given.containsKey(field)) {
                notChecked.add(missing(locale, field, "review.notchecked.not_given", label(locale, field)));
            } else if (!applies && given.containsKey(field)) {
                notChecked.add(missing(locale, field, "review.notchecked.not_a_field", label(locale, field), name(marketplace)));
                given.remove(field);
            }
        }
        String productType = ProductWords.typeOf(request.product())
                .filter(type -> rulesets.ruleset().productClasses().types().containsKey(type)).orElse(null);
        if (productType == null && request.product() != null && !request.product().isBlank()) {
            notChecked.add(missing(locale, "product", "review.notchecked.product"));
        }
        CheckRequest check = new CheckRequest(marketplace, listing(given));
        List<Found> found = new ArrayList<>();
        Completeness completeness = Completeness.COMPLETE;

        CheckResult rules = checks.check(clientId, check);
        for (int i = 0; i < rules.findings().size(); i++) {
            CheckResult.FindingView finding = rules.findings().get(i);
            // a rule about a field that was not given (a price, say) says nothing here: the field is listed as not checked
            if (finding.severity() == Severity.INFO || finding.field() == null || !given.containsKey(base(finding.field()))) {
                continue;
            }
            found.add(new Found(finding.severity() == Severity.ERROR ? Level.NOW : Level.WATCH, finding.field(), cut(finding.value(), ""), null, null,
                    sentences.getOr(locale, "review.rule." + finding.ruleId() + ".why", "review.rule.other.why", label(locale, finding.field())),
                    sentences.getOr(locale, "review.rule." + finding.ruleId() + ".fix", "review.rule.other.fix", label(locale, finding.field())),
                    new FeedbackAddress(Pack.LISTING_RULES.id(), rules.checkId(), i), null, null));
        }

        String catalogVersion = null;
        String trademarkVersion = null;
        String analysisVersion = null;
        try {
            TrademarkCheckResult trademark = trademarks.check(clientId, check, productType);
            trademarkVersion = trademark.rulesetVersion();
            analysisVersion = trademark.analysisVersion();
            boolean served = trademark.catalogStatus() == TrademarkCheckResult.CatalogStatus.SERVED;
            catalogVersion = served ? trademark.catalogVersion() : null;
            if (trademark.completeness() != Completeness.COMPLETE) {
                completeness = Completeness.INCOMPLETE;
                notChecked.add(missing(locale, "trademark", served ? "review.notchecked.trademark_rules" : "review.notchecked.trademark_catalog"));
            }
            for (int i = 0; i < trademark.findings().size(); i++) {
                TrademarkCheckResult.FindingView finding = trademark.findings().get(i);
                if (finding.risk() != RiskLevel.HIGH && finding.risk() != RiskLevel.MEDIUM) {
                    continue;
                }
                found.add(trademark(locale, finding.ruleId(), finding.source(), finding.risk(), finding.field(), finding.snippet(), finding.mark(),
                        finding.matchType(), finding.sourceIds(), finding.insideColorPhrase(), trademark.catalogVersion(), trademark.rulesetVersion(),
                        new FeedbackAddress(Pack.TRADEMARK_RISK.id(), trademark.checkId(), i), null));
            }
        } catch (TrademarkUnavailableException e) {
            completeness = Completeness.INCOMPLETE;
            notChecked.add(missing(locale, "trademark", "review.notchecked.trademark_catalog"));
        }

        if (given.containsKey("printed_text")) {
            try {
                ListingClasses classes = productType != null ? trademarks.chosenClasses(List.of(productType))
                        : trademarks.listingClassesOf(check, Set.of()).orElse(null);
                ObjectNode printed = JsonNodeFactory.instance.objectNode().put("title", given.get("printed_text").get(0));
                List<String> beside = given.entrySet().stream().filter(entry -> !entry.getKey().equals("printed_text"))
                        .flatMap(entry -> entry.getValue().stream()).toList();
                TrademarkResult result = trademarks.evaluatePrinted(clientId, null, new CheckRequest(marketplace, printed), classes, beside);
                catalogVersion = catalogVersion != null ? catalogVersion : result.catalogVersion();
                trademarkVersion = trademarkVersion != null ? trademarkVersion : result.rulesetVersion();
                if (result.completeness() != Completeness.COMPLETE && completeness == Completeness.COMPLETE) {
                    completeness = Completeness.INCOMPLETE;
                    notChecked.add(missing(locale, "printed_text", "review.notchecked.trademark_rules"));
                }
                for (TrademarkFinding finding : result.findings()) {
                    if (finding.risk() != RiskLevel.HIGH && finding.risk() != RiskLevel.MEDIUM) {
                        continue;
                    }
                    var evidence = finding.evidence();
                    found.add(trademark(locale, finding.ruleId(), finding.source(), finding.risk(), "printed_text", evidence.snippet(),
                            evidence.matchedMark(), evidence.matchType(), evidence.sourceIds(), evidence.insideColorPhrase(), result.catalogVersion(),
                            result.rulesetVersion(), null,
                            new ReviewLog.PrintedCause(finding.ruleId(), finding.source() == FindingSource.CATALOG, finding.risk().name(),
                                    analysisVersion != null ? analysisVersion : result.rulesetVersion(), result.rulesetVersion(), result.catalogVersion())));
                }
            } catch (TrademarkUnavailableException e) {
                completeness = Completeness.INCOMPLETE;
                notChecked.add(missing(locale, "printed_text", "review.notchecked.trademark_catalog"));
            }
        }

        // one cause for one mark or rule in one place, the worst first
        Map<String, Found> once = new LinkedHashMap<>();
        found.stream().sorted(Comparator.comparing(Found::level).thenComparingInt(cause -> FIELDS.indexOf(base(cause.field()))))
                .forEach(cause -> once.putIfAbsent(cause.field() + "|" + (cause.mark() == null ? cause.why() : cause.mark().toLowerCase(Locale.ROOT)), cause));
        List<Found> ordered = List.copyOf(once.values());
        List<Found> shown = ordered.subList(0, Math.min(MAX_CAUSES, ordered.size()));
        Level level = ordered.stream().map(Found::level).min(Comparator.naturalOrder())
                .orElse(completeness == Completeness.COMPLETE ? Level.OK : Level.WATCH);

        UUID reviewId = UUID.randomUUID();
        Map<String, String> ownerNames = owners.of(catalogVersion, shown.stream().map(Found::serial).filter(Objects::nonNull).distinct().toList());
        List<ReviewLog.PrintedCause> printed = new ArrayList<>();
        List<Cause> causes = new ArrayList<>();
        List<ReviewContextEvidence.Candidate> candidates = new ArrayList<>();
        for (Found cause : shown) {
            FeedbackAddress address = cause.address();
            if (address == null) {
                address = new FeedbackAddress(Pack.TRADEMARK_RISK.id(), reviewId, printed.size());
                printed.add(cause.printed());
            }
            if (Boolean.TRUE.equals(request.explainContext()) && cause.evidence() != null) {
                candidates.add(cause.evidence().withAddress(address));
            }
            causes.add(new Cause(cause.level(), sentences.level(locale, cause.level()), cause.field(), cause.words(), cut(cause.mark(), null),
                    cut(cause.serial() == null ? null : ownerNames.get(cause.serial()), null), cause.serial(), cause.why(), cause.fix(), address));
        }
        log.record(reviewId, clientId, caller, ReviewLog.REVIEW_TOOL, marketplace, level, completeness, ordered.size(), printed);
        LocalDate catalogDate = dates.of(catalogVersion).orElse(null);
        String reviewedCatalog = catalogVersion;
        String reviewedRules = trademarkVersion;
        Completeness reviewedCompleteness = completeness;
        ContextAdvisory advisory = Boolean.TRUE.equals(request.explainContext()) ? intelligence.advise(clientId, locale, () -> {
            Set<Integer> productClasses = productType == null
                    ? trademarks.listingClassesOf(check, Set.of()).map(c -> Set.copyOf(c.classes())).orElse(Set.of())
                    : Set.copyOf(rulesets.ruleset().productClasses().types().getOrDefault(productType, List.of()));
            return contextEvidence.resolve(clientId, marketplace, reviewedCatalog, reviewedRules, catalogDate,
                    reviewedCompleteness, productType, productClasses, candidates, locale);
        }) : null;
        return new ListingReviewResponse(reviewId, level, sentences.level(locale, level), completeness, notChecked, causes, ordered.size() - shown.size(),
                catalogDate, rules.rulesetVersion(), trademarkVersion, sentences.get(locale, "review.disclaimer"), advisory);
    }

    private Found trademark(Locale locale, String ruleId, FindingSource source, RiskLevel risk, String field, String snippet, String mark,
                            MatchType matchType, List<String> sourceIds, boolean color, String catalogVersion, String rulesetVersion,
                            FeedbackAddress address, ReviewLog.PrintedCause printed) {
        Level level = risk == RiskLevel.HIGH ? Level.NOW : Level.WATCH;
        String words = cut(snippet, "");
        String why = source == FindingSource.WATCHLIST ? "review.why.watchlist"
                : "famous_name".equals(ruleId) ? "review.why.famous"
                : mark == null ? "review.why.context"
                : SIMILAR.contains(matchType) ? "review.why.similar" : "review.why.catalog";
        String serial = null;
        if (source == FindingSource.CATALOG && sourceIds != null) {
            Matcher match = SERIAL.matcher(String.join(",", sourceIds));
            serial = match.find() ? match.group(1) : null;
        }
        return new Found(level, field, words, mark, serial, sentences.get(locale, why, words, cut(mark, "")),
                sentences.get(locale, "review.fix.trademark." + level.name(), label(locale, field)), address, printed,
                new ReviewContextEvidence.Candidate(address, field, ruleId, mark, source, matchType, color,
                        sourceIds == null ? List.of() : sourceIds, catalogVersion, rulesetVersion));
    }

    private NotChecked missing(Locale locale, String part, String key, Object... args) {
        return new NotChecked(part, sentences.get(locale, key, args));
    }

    private String label(Locale locale, String field) {
        return sentences.getOr(locale, "review.field." + base(field), "review.field.listing");
    }

    /** The fields that hold something, each as its texts; a list sent as one text is split where the marketplace's forms split it. */
    private static Map<String, List<String>> given(ListingReviewRequest request) {
        Map<String, List<String>> given = new LinkedHashMap<>();
        put(given, "title", List.of(request.title()));
        put(given, "tags", split(request.tags(), "[,\\n\\r]+"));
        put(given, "bullet_points", split(request.bulletPoints(), "[\\n\\r]+"));
        put(given, "description", one(request.description()));
        put(given, "search_terms", one(request.searchTerms()));
        put(given, "brand", one(request.brand()));
        put(given, "printed_text", one(request.printedText()));
        return given;
    }

    private static List<String> one(String value) {
        return value == null ? List.of() : List.of(value);
    }

    private static List<String> split(List<String> values, String separator) {
        return values == null ? List.of() : values.stream().filter(Objects::nonNull).flatMap(value -> Arrays.stream(value.split(separator))).toList();
    }

    private static void put(Map<String, List<String>> given, String field, List<String> values) {
        List<String> kept = values.stream().map(String::strip).filter(value -> !value.isEmpty()).toList();
        if (!kept.isEmpty()) {
            given.put(field, kept);
        }
    }

    /** The listing in the marketplace's JSON, of the given fields only; the printed text is not a field of it. */
    private static ObjectNode listing(Map<String, List<String>> given) {
        ObjectNode listing = JsonNodeFactory.instance.objectNode();
        given.forEach((field, values) -> {
            if (field.equals("tags") || field.equals("bullet_points")) {
                var array = listing.putArray(field);
                values.forEach(array::add);
            } else if (!field.equals("printed_text")) {
                listing.put(field, values.get(0));
            }
        });
        return listing;
    }

    private static String name(String marketplace) {
        return marketplace.charAt(0) + marketplace.substring(1).toLowerCase(Locale.ROOT);
    }

    private static String base(String field) {
        int bracket = field.indexOf('[');
        return bracket < 0 ? field : field.substring(0, bracket);
    }

    /** At most 80 characters of a value, so that the answer stays short; {@code absent} for no value. */
    private static String cut(String value, String absent) {
        if (value == null) {
            return absent;
        }
        return value.codePointCount(0, value.length()) <= MAX_WORDS ? value : value.substring(0, value.offsetByCodePoints(0, MAX_WORDS)) + "…";
    }
}
