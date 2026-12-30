package com.thanhdatpb.listingguard.api.policy;

import static com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Retrieval.HYBRID;
import static com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Retrieval.LEXICAL;
import static com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Retrieval.SEMANTIC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Authority;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Disposition;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Domain;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Retrieval;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Chunk;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Citation;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Scored;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

class KnowledgeRankingTest {

    @Test
    void semanticOrdersBySimilarityAndHybridFusesBothRanks() {
        var rows = List.of(row(1, Authority.SYNTHETIC_FIXTURE, "Guidance", 0, 0.5, 0.1),
                row(2, Authority.SYNTHETIC_FIXTURE, "Guidance", 0, 0.0, 0.9),
                row(3, Authority.SYNTHETIC_FIXTURE, "Guidance", 0, 0.0, 0.2));

        assertThat(documents(PolicyKnowledgeStore.ranked(rows, SEMANTIC))).containsExactly(2L, 3L, 1L);
        // lexical ranks 1, 2, 2 and semantic ranks 3, 1, 2
        assertThat(documents(PolicyKnowledgeStore.ranked(rows, HYBRID))).containsExactly(2L, 1L, 3L);
    }

    @Test
    void hybridGivesRowsWithTheSameScoreTheSameRank() {
        var rows = List.of(row(1, Authority.SYNTHETIC_FIXTURE, "Guidance", 0, 0.0, 0.2),
                row(2, Authority.SYNTHETIC_FIXTURE, "Guidance", 0, 0.0, 0.3));

        // ranked by id where the keyword scores are equal, the two would add up to the same and 1 would be first
        assertThat(documents(PolicyKnowledgeStore.ranked(rows, HYBRID))).containsExactly(2L, 1L);
    }

    @Test
    void hybridFusesTheBestScoresOfADocumentAndCitesOneChunkOfIt() {
        // document 2 has the keyword in one chunk and the closest meaning in another
        var rows = List.of(row(1, Authority.SYNTHETIC_FIXTURE, "Guidance", 0, 0.3, 0.8),
                row(2, Authority.SYNTHETIC_FIXTURE, "Guidance", 0, 0.5, 0.1),
                row(2, Authority.SYNTHETIC_FIXTURE, "Guidance", 1, 0.0, 0.9),
                row(2, Authority.SYNTHETIC_FIXTURE, "Guidance", 2, 0.0, 0.5));

        var ranked = PolicyKnowledgeStore.ranked(rows, HYBRID);

        assertThat(documents(ranked)).containsExactly(2L, 1L);
        assertThat(ranked.getFirst().reference().chunkId()).isEqualTo(21);
    }

    @Test
    void authorityComesBeforeAnyScoreAndACaseIsCitedByItsReviewDecision() {
        var rows = List.of(row(1, Authority.SYNTHETIC_FIXTURE, "Guidance", 0, 0.9, 0.9),
                row(2, Authority.APPROVED_INTERNAL_SOP, "Guidance", 0, 0.0, 0.1),
                row(3, Authority.REVIEWED_HISTORICAL_CASE, "Original finding", 0, 0.9, 0.9),
                row(3, Authority.REVIEWED_HISTORICAL_CASE, "Review decision", 1, 0.0, 0.0));

        var ranked = PolicyKnowledgeStore.ranked(rows, HYBRID);

        assertThat(documents(ranked)).containsExactly(2L, 3L, 1L);
        assertThat(ranked.get(1).reference().section()).isEqualTo("Synthetic > Review decision");
    }

    @Test
    void projectThenProductThenBrandKnowledgeComeBeforeAnyScore() {
        var rows = List.of(scoped(1, false, false, false, 0.9, 0.9),
                scoped(2, false, false, true, 0.2, 0.2),
                scoped(3, false, true, false, 0.1, 0.1),
                scoped(4, true, false, false, 0.0, 0.0));

        for (Retrieval mode : List.of(SEMANTIC, HYBRID)) {
            assertThat(documents(PolicyKnowledgeStore.ranked(rows, mode))).as("%s", mode).containsExactly(4L, 3L, 2L, 1L);
        }
    }

    @Test
    void theRetrievalSettingIsReadAndAnEmptyOneIsLexical() {
        var runner = new ApplicationContextRunner().withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withUserConfiguration(KnowledgeVectors.class);

        runner.run(context -> assertThat(context.getBean(KnowledgeVectors.class).mode()).isEqualTo(LEXICAL));
        runner.withPropertyValues("listing-guard.policies.knowledge.retrieval=HYBRID")
                .run(context -> assertThat(context.getBean(KnowledgeVectors.class).mode()).isEqualTo(HYBRID));
        runner.withPropertyValues("listing-guard.policies.knowledge.retrieval=")
                .run(context -> assertThat(context.getBean(KnowledgeVectors.class).mode()).isEqualTo(LEXICAL));
    }

    private static List<Long> documents(List<Chunk> chunks) {
        return chunks.stream().map(chunk -> chunk.reference().documentId()).toList();
    }

    private static Scored row(long document, Authority authority, String section, int ordinal, double lexical, double similarity) {
        return new Scored(chunk(document, authority, section, ordinal), ordinal, false, false, false, lexical, similarity);
    }

    private static Scored scoped(long document, boolean project, boolean product, boolean brand, double lexical, double similarity) {
        return new Scored(chunk(document, Authority.SYNTHETIC_FIXTURE, "Guidance", 0), 0, project, product, brand, lexical, similarity);
    }

    private static Chunk chunk(long document, Authority authority, String section, int ordinal) {
        Disposition disposition = authority == Authority.REVIEWED_HISTORICAL_CASE ? Disposition.REJECTED_IN_CASE : Disposition.CHECK;
        var citation = new Citation(document * 10 + ordinal, document, "doc-" + document, 1, Topic.EVIDENCE_GAP, Domain.INTERNAL_SOP,
                authority, disposition, "fixture:doc-" + document, "0".repeat(64), "Synthetic", "Synthetic > " + section, "text");
        return new Chunk(citation, "text", "0".repeat(64), 3);
    }
}
