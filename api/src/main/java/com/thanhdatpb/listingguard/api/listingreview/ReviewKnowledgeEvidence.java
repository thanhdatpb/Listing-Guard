package com.thanhdatpb.listingguard.api.listingreview;

import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.KnowledgeAdvice;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.KnowledgeCitation;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory.Relevance;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Fact;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence.Surface;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Scope;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Reading;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Status;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

@Component
class ReviewKnowledgeEvidence {
    private final PolicyKnowledgeStore store;
    private final ReviewSentences sentences;
    private final boolean enabled;

    ReviewKnowledgeEvidence(PolicyKnowledgeStore store, ReviewSentences sentences,
                            @Value("${listing-guard.llm.context.knowledge-reading-enabled:false}") boolean enabled) {
        this.store = store;
        this.sentences = sentences;
        this.enabled = enabled;
    }

    List<KnowledgeAdvice> reading(UUID tenant, String marketplace, String product, List<Fact> facts,
                                  Map<ListingReviewResponse.FeedbackAddress, String> exactBrands, Locale locale) {
        if (!enabled) {
            return List.of();
        }
        // The chat review has no authorized project identity. Project documents never reach this API.
        var scope = new Scope(tenant, null, marketplace);
        record Query(Topic topic, String brand) { }
        var byQuery = new HashMap<Query, Reading>();
        List<KnowledgeAdvice> results = new ArrayList<>();
        for (Fact fact : facts) {
            Topic topic = topic(fact);
            String brand = topic == Topic.BRAND_REFERENCE ? exactBrands.get(fact.address()) : null;
            Reading reading = byQuery.computeIfAbsent(new Query(topic, brand),
                    key -> read(scope, product, key.topic(), key.brand()));
            String guidance = sentences.get(locale, "review.knowledge." + (reading.status() == Status.READY ? topic : reading.status()));
            var citations = reading.citations().stream().map(citation -> new KnowledgeCitation(
                    citation.chunkId(), citation.documentId(), citation.version(), citation.domain(), citation.authority(),
                    citation.disposition(), citation.sourceHash())).toList();
            results.add(new KnowledgeAdvice(fact.address(), reading.status(), topic, guidance, true, citations));
        }
        return List.copyOf(results);
    }

    private Reading read(Scope scope, String product, Topic topic, String brand) {
        try {
            return store.read(scope, product, topic, brand);
        } catch (DataAccessException | TransactionException e) {
            return new Reading(Status.UNAVAILABLE, topic, List.of());
        }
    }

    private static Topic topic(Fact fact) {
        if (fact.surface() == Surface.PRINTED_TEXT) {
            return Topic.PRINTED_TEXT;
        }
        if (fact.famousName() || fact.surface() == Surface.BRAND) {
            return Topic.BRAND_REFERENCE;
        }
        if (fact.ordinaryCue()) {
            return Topic.ORDINARY_USAGE;
        }
        return fact.relevance() == Relevance.NICE_OVERLAP ? Topic.EVIDENCE_GAP : Topic.PRODUCT_RELEVANCE;
    }
}
