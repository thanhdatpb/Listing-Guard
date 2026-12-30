package com.thanhdatpb.listingguard.api.listingreview;

import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.FeedbackAddress;
import com.thanhdatpb.listingguard.api.trademark.CatalogDates;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.FindingSource;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The advisory of {@link ContextIntelligence} for the findings of a checked design (AI-MM01), treated as printed words. The same gates, budget, validation and
 * fallback as a listing review: only derived facts reach a model, never a picture, the text read or typed, or a name of the tenant.
 */
@Component
public class DesignExplanation {

    /** A finding of a check: {@code index} is its place among the findings of the check, which the advisory refers to. */
    public record Finding(int index, String pack, String ruleId, FindingSource source, String mark, String serial) {
    }

    /** What the check kept and was compared with. {@code productType} is the one product named, null for none or several. */
    public record Request(UUID clientId, UUID checkId, String marketplace, String catalogVersion, String rulesetVersion, boolean complete,
                          String productType, Set<Integer> productClasses, List<Finding> findings) {
    }

    private final ContextIntelligence intelligence;
    private final ReviewContextEvidence evidence;
    private final CatalogDates dates;

    DesignExplanation(ContextIntelligence intelligence, ReviewContextEvidence evidence, CatalogDates dates) {
        this.intelligence = intelligence;
        this.evidence = evidence;
        this.dates = dates;
    }

    /** At most as many findings as a listing review explains, in the order given: the worst first. */
    public ContextAdvisory explain(Request request, Locale locale) {
        List<ReviewContextEvidence.Candidate> candidates = request.findings().stream().limit(ListingReviewService.MAX_CAUSES)
                .map(finding -> new ReviewContextEvidence.Candidate(new FeedbackAddress(finding.pack(), request.checkId(), finding.index()), "printed_text",
                        finding.ruleId(), finding.mark(), finding.source(), null, false,
                        finding.serial() == null ? List.of() : List.of("uspto:" + finding.serial()), request.catalogVersion(), request.rulesetVersion()))
                .toList();
        return intelligence.adviseDesign(request.clientId(), locale, () -> evidence.resolve(request.clientId(), request.marketplace(), request.catalogVersion(),
                request.rulesetVersion(), dates.of(request.catalogVersion()).orElse(null),
                request.complete() ? Completeness.COMPLETE : Completeness.INCOMPLETE, request.productType(), request.productClasses(), candidates, locale));
    }
}
