package com.thanhdatpb.listingguard.api.listingreview;

import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.FeedbackAddress;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore;
import com.thanhdatpb.listingguard.api.trademark.CatalogDates;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.FindingSource;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * The advisory of {@link ContextIntelligence} for the trademark findings stored with a listing (AI-CP01). The same gates, budget, validation and fallback as a
 * listing review: only derived facts reach a model, never the text of the listing or a name of the tenant or of a person.
 */
@Component
public class ListingExplanation {

    /** The most findings one answer explains: the first of the request, which names the worst first. */
    public static final int MAX_FINDINGS = ListingReviewService.MAX_CAUSES;

    /** A stored trademark finding; {@code index} is its place in the request, which the explanations refer to. */
    public record Finding(int index, String pack, String ruleId, FindingSource source, String field, String mark, String serial) {
    }

    /** What the stored check was compared with. {@code productClasses} is empty when nothing says what the product is. */
    public record Request(UUID clientId, UUID listingId, String marketplace, String catalogVersion, boolean complete, Set<Integer> productClasses,
                          List<Finding> findings) {
    }

    /** The advisory and the reviewed-knowledge topics of the explained findings, in their order, worst first. */
    public record Explained(ContextAdvisory advisory, List<Topic> topics) {
    }

    /** The server's sentence about a topic and the reading it stands on: the citations name reviewed documents, of which the sentence repeats no text. */
    public record Knowledge(String guidance, PolicyKnowledgeStore.Reading reading) {
    }

    private final ContextIntelligence intelligence;
    private final ReviewContextEvidence evidence;
    private final ReviewKnowledgeEvidence knowledge;
    private final CatalogDates dates;
    private final TrademarkRulesets rulesets;

    ListingExplanation(ContextIntelligence intelligence, ReviewContextEvidence evidence, ReviewKnowledgeEvidence knowledge, CatalogDates dates,
                       TrademarkRulesets rulesets) {
        this.intelligence = intelligence;
        this.evidence = evidence;
        this.knowledge = knowledge;
        this.dates = dates;
        this.rulesets = rulesets;
    }

    /** Whether a model may be asked about this tenant's findings at all. */
    public boolean modelAllowed(UUID tenant) {
        return intelligence.allows(tenant);
    }

    /** Reviewed knowledge about a topic, for the tenant and the project of the listing; empty while reading it is off. */
    public Optional<Knowledge> knowledge(UUID tenant, UUID project, String marketplace, Topic topic, Locale locale) {
        return knowledge.about(tenant, project, marketplace, topic, locale);
    }

    /** Official policy pages for a person to read; no claim of this application about what they say. */
    public List<ContextAdvisory.PolicySource> policies(String marketplace, Locale locale) {
        return evidence.policies(marketplace, locale);
    }

    /** The server's own sentences about the findings, with no model and no budget. */
    public ContextAdvisory describe(Request request, Locale locale) {
        return intelligence.describe(locale, () -> resolve(request, locale));
    }

    /**
     * The findings explained, with the model's choice of lens and action where the gates and the budget allow; the status says whether they did. Where the
     * model gave nothing, the explanations are the server's own, so an answer never depends on it.
     */
    public Explained explain(Request request, Locale locale) {
        // the model's advisory may be made on another thread that is left behind at its deadline
        var topics = new AtomicReference<List<Topic>>(List.of());
        Supplier<ContextIntelligence.Input> resolved = () -> {
            ContextIntelligence.Input input = resolve(request, locale);
            topics.set(input.facts().stream().map(ReviewKnowledgeEvidence::topicOf).distinct().toList());
            return input;
        };
        ContextAdvisory advisory = intelligence.advise(request.clientId(), locale, resolved);
        if (advisory.explanations().isEmpty() && !request.findings().isEmpty()) {
            ContextAdvisory own = intelligence.describe(locale, resolved);
            advisory = new ContextAdvisory(advisory.status(), own.promptVersion(), own.catalogVersion(), own.rulesetVersion(), own.explanations(),
                    own.policyReading(), null);
        }
        return new Explained(advisory, topics.get());
    }

    private ContextIntelligence.Input resolve(Request request, Locale locale) {
        // shortcut: a stored check keeps no trademark ruleset version, so the served one is taken; a changed ruleset makes the audit run again
        String ruleset = rulesets.ruleset().version();
        List<ReviewContextEvidence.Candidate> candidates = request.findings().stream().limit(MAX_FINDINGS)
                .map(finding -> new ReviewContextEvidence.Candidate(new FeedbackAddress(finding.pack(), request.listingId(), finding.index()),
                        field(finding.field()), finding.ruleId(), finding.mark(), finding.source(), null, false,
                        finding.serial() == null ? List.of() : List.of("uspto:" + finding.serial()), request.catalogVersion(), ruleset))
                .toList();
        return evidence.resolve(request.clientId(), request.marketplace(), request.catalogVersion(), ruleset, dates.of(request.catalogVersion()).orElse(null),
                request.complete() ? Completeness.COMPLETE : Completeness.INCOMPLETE, null, request.productClasses(), candidates, locale);
    }

    /** The field as the context evidence names it: without its place in a list; the text on the product, typed or read from a picture, is printed text. */
    private static String field(String stored) {
        String name = stored == null ? "listing" : stored.replaceFirst("\\[.*", "");
        return ListingAuditor.DESIGN_TEXT_FIELD.equals(name) || ListingAuditor.IMAGE_OCR_FIELD.equals(name) ? "printed_text" : name;
    }
}
