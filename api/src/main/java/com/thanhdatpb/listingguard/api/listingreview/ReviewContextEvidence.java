package com.thanhdatpb.listingguard.api.listingreview;

import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Gap;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.PolicySource;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Relevance;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Fact;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Input;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Surface;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.FeedbackAddress;
import com.thanhdatpb.listingguard.api.policy.AnalyzerPolicyRetrieval;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
import com.thanhdatpb.listingguard.api.trademark.judge.JudgeContext;
import com.thanhdatpb.listingguard.api.trademark.judge.JudgeEvidenceGatherer;
import com.thanhdatpb.listingguard.core.listing.Listing;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.Evidence;
import com.thanhdatpb.listingguard.trademark.FindingSource;
import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Resolves context only for references emitted by the current review. Free text stays inside the review. */
@Component
class ReviewContextEvidence {
    record Candidate(FeedbackAddress address, String field, String rule, String mark, FindingSource source, MatchType match,
                     boolean color, List<String> sourceIds, String catalogVersion, String rulesetVersion) {
        Candidate withAddress(FeedbackAddress finding) {
            return new Candidate(finding, field, rule, mark, source, match, color, sourceIds, catalogVersion, rulesetVersion);
        }
    }

    private static final Pattern SERIAL = Pattern.compile("uspto:([0-9]{8})");

    private final TrademarkCatalogRuntime runtime;
    private final JudgeEvidenceGatherer gatherer;
    private final Clock clock;
    private final int maxCatalogAgeDays;
    private final AnalyzerPolicyRetrieval policy;
    private final ReviewGoodsEvidence goods;
    private final ReviewKnowledgeEvidence knowledge;
    private final boolean policyReadingEnabled;

    ReviewContextEvidence(TrademarkCatalogRuntime runtime, JudgeEvidenceGatherer gatherer, Clock clock, AnalyzerPolicyRetrieval policy, ReviewGoodsEvidence goods,
                          ReviewKnowledgeEvidence knowledge,
                          @Value("${listing-guard.llm.context.policy-reading-enabled:false}") boolean policyReadingEnabled,
                          @Value("${listing-guard.llm.context.max-catalog-age-days:45}") int maxCatalogAgeDays) {
        this.runtime = runtime;
        this.gatherer = gatherer;
        this.clock = clock;
        this.maxCatalogAgeDays = maxCatalogAgeDays;
        this.policy = policy;
        this.goods = goods;
        this.knowledge = knowledge;
        this.policyReadingEnabled = policyReadingEnabled;
    }

    Input resolve(UUID client, String marketplace, String catalogVersion, String rulesetVersion, LocalDate catalogDate,
                  Completeness completeness, String productType, Set<Integer> productClasses, List<Candidate> candidates, Locale locale) {
        var serving = serving(client, marketplace);
        var today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        boolean verified = serving != null && completeness == Completeness.COMPLETE
                && serving.catalogVersion().equals(catalogVersion) && serving.scanner().ruleset().version().equals(rulesetVersion)
                && candidates.stream().allMatch(candidate -> Objects.equals(candidate.catalogVersion(), catalogVersion)
                        && Objects.equals(candidate.rulesetVersion(), rulesetVersion))
                && catalogDate != null && !catalogDate.isAfter(today) && !catalogDate.isBefore(today.minusDays(maxCatalogAgeDays));
        var catalog = verified ? serving.scanner().catalog() : null;
        var normalizer = catalog == null ? null : new TextNormalizer(serving.scanner().ruleset().normalization());
        var forms = normalizer == null ? List.<String>of() : candidates.stream()
                .filter(candidate -> candidate.source() == FindingSource.CATALOG && candidate.mark() != null)
                .map(candidate -> normalizer.normalizeMark(candidate.mark())).distinct().toList();
        var marks = forms.isEmpty() ? java.util.Map.<String, CatalogMark>of() : catalog.findExact(forms);
        var goodsMatches = marks.isEmpty() ? Set.<String>of() : goods.matchingSources(catalogVersion, productType, productClasses,
                candidates.stream().filter(candidate -> candidate.source() == FindingSource.CATALOG)
                        .flatMap(candidate -> candidate.sourceIds().stream().limit(5)).toList());
        var facts = new ArrayList<Fact>();
        var exactBrands = new HashMap<ListingReviewResponse.FeedbackAddress, String>();
        for (Candidate candidate : candidates) {
            CatalogMark mark = forms.isEmpty() || candidate.source() != FindingSource.CATALOG || candidate.mark() == null ? null
                    : marks.get(normalizer.normalizeMark(candidate.mark()));
            List<String> sourceSample = candidate.sourceIds().stream().limit(5).toList();
            if (mark != null && (sourceSample.isEmpty() || !mark.sourceIds().containsAll(sourceSample))) {
                mark = null;
            }
            var gaps = new ArrayList<Gap>();
            if (!verified) {
                gaps.add(Gap.CATALOG_UNVERIFIED);
            }
            if (productClasses.isEmpty()) {
                gaps.add(Gap.PRODUCT);
            }
            gaps.add(Gap.POLICY);
            Surface surface = switch (candidate.field()) {
                case "printed_text" -> Surface.PRINTED_TEXT;
                case "brand" -> Surface.BRAND;
                case "search_terms" -> Surface.SEARCH_TERMS;
                default -> Surface.TEXT;
            };
            if (surface == Surface.PRINTED_TEXT) {
                gaps.add(Gap.OCR);
                gaps.add(Gap.IMAGE_LOGO);
            }
            Boolean overlap = null;
            Long deadStatusDays = null;
            boolean ordinary = candidate.color();
            if (mark != null) {
                if (candidate.match() == MatchType.EXACT && candidate.address() != null) {
                    exactBrands.put(candidate.address(), candidate.mark());
                }
                // no source ids: the TSDR status is then read for every record of the mark, so "all dead" is never said of a sample
                var finding = new Evidence(candidate.field(), 0, 0, null, null, candidate.mark(), candidate.match(), null,
                        catalogVersion, candidate.rule(), candidate.color(), List.of(), List.of());
                // Public catalog/TSDR only. Verified tenant review history is deliberately outside this request.
                var context = gatherer.gather(new JudgeContext(null, marketplace, productClasses), finding, mark);
                overlap = context.productClassOverlap();
                ordinary |= mark.commonWord() || Boolean.TRUE.equals(context.dictionaryWord());
                if (context.tsdr() != null && "DEAD".equals(context.tsdr().statusClass())
                        && context.tsdr().ageDays() <= maxCatalogAgeDays) {
                    gaps.add(Gap.CONFLICT);
                    deadStatusDays = context.tsdr().ageDays();
                }
            }
            boolean sampledProductMatch = mark != null && sourceSample.stream().anyMatch(goodsMatches::contains);
            boolean goodsProductCue = sampledProductMatch && Boolean.TRUE.equals(overlap);
            if (sampledProductMatch && Boolean.FALSE.equals(overlap) && !gaps.contains(Gap.CONFLICT)) {
                gaps.add(Gap.CONFLICT);
            }
            if (!goodsProductCue) {
                gaps.add(Gap.GOODS_SERVICES);
            }
            gaps.add(Gap.REGISTRATION_UNVERIFIED);
            facts.add(new Fact(candidate.address(), surface, candidate.match(), "famous_name".equals(candidate.rule()), ordinary, goodsProductCue,
                    overlap == null ? Relevance.UNKNOWN : overlap ? Relevance.NICE_OVERLAP : Relevance.NICE_NO_OVERLAP, List.copyOf(gaps),
                    // a mark merged from several records has one Nice class list but no single registration to name
                    candidate.field(), candidate.mark(), mark == null || mark.sourceIds().size() != 1 ? null : serial(sourceSample), deadStatusDays,
                    candidate.source() == FindingSource.WATCHLIST));
        }
        boolean contextual = facts.size() > 1 || facts.stream().anyMatch(Fact::needsContext);
        List<PolicySource> reading = verified && contextual && policyReadingEnabled ? policyReading(marketplace, locale) : List.of();
        List<Fact> snapshot = List.copyOf(facts);
        return new Input(marketplace, catalogVersion, rulesetVersion, verified, snapshot, reading,
                () -> knowledge.reading(client, marketplace, productType, snapshot, exactBrands, locale));
    }

    /** Official policy pages of the verified retrieval snapshot, for a person to read; empty while reading them is off or nothing is ready. */
    List<PolicySource> policies(String marketplace, Locale locale) {
        return policyReadingEnabled ? policyReading(marketplace, locale) : List.of();
    }

    /** The serial number of a record the served catalog confirmed; null when none of its sources is a USPTO one. */
    private static String serial(List<String> sources) {
        return sources.stream().map(SERIAL::matcher).filter(Matcher::matches).map(match -> match.group(1)).findFirst().orElse(null);
    }

    private List<PolicySource> policyReading(String marketplace, Locale locale) {
        // Configured generic probes only. Embeddings never receive this review's listing or tenant data.
        var empty = new Listing(null, null, List.of(), null, null, List.of(), List.of(), null, null, null);
        var snapshot = policy.retrieve(marketplace, locale.getLanguage(), empty);
        if (snapshot.status() != AnalyzerPolicyRetrieval.Status.READY) {
            return List.of();
        }
        return snapshot.evidence().stream().limit(3).map(row -> new PolicySource(row.chunk().chunkId(),
                row.chunk().url(), row.chunk().version(), row.sourceHash())).toList();
    }

    private TrademarkCatalogRuntime.Serving serving(UUID client, String marketplace) {
        try {
            return runtime.demoServing(client, marketplace, java.util.Map.of()).orElseGet(() -> runtime.serving(marketplace));
        } catch (TrademarkUnavailableException e) {
            return null;
        }
    }
}
