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
import java.util.Optional;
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
            results.add(advice(fact.address(), reading, topic, locale));
        }
        return List.copyOf(results);
    }

    /** What the reviewed knowledge says about a topic a person asked about, for the project of a listing they see (AI-CP01); empty while reading is off. */
    Optional<KnowledgeAdvice> topic(UUID tenant, UUID project, String marketplace, Topic topic, Locale locale) {
        if (!enabled) {
            return Optional.empty();
        }
        return Optional.of(advice(null, read(new Scope(tenant, project, marketplace), null, topic, null), topic, locale));
    }

    /** The server's sentence and the reference of each source: never the title or the text of a document. */
    private KnowledgeAdvice advice(ListingReviewResponse.FeedbackAddress finding, Reading reading, Topic topic, Locale locale) {
        String guidance = sentences.get(locale, "review.knowledge." + (reading.status() == Status.READY ? topic : reading.status()));
        var citations = reading.citations().stream().map(citation -> new KnowledgeCitation(
                citation.chunkId(), citation.documentId(), citation.version(), citation.domain(), citation.authority(),
                citation.disposition(), citation.sourceHash())).toList();
        return new KnowledgeAdvice(finding, reading.status(), topic, guidance, true, citations);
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
