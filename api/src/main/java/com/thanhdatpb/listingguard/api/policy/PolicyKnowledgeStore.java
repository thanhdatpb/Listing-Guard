package com.thanhdatpb.listingguard.api.policy;

import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Approval;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Authority;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Disposition;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Domain;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Fixture;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Scope;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.rag.analysis.CitationVerifier;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/** Metadata-scoped access to the same document and chunk tables used by the policy analyzer. */
@Repository
public class PolicyKnowledgeStore {
    public static final int TOP_K = 3;
    private static final int MAX_CANDIDATES = 40;
    private static final int QUOTE_CHARS = 240;
    private static final String EXACT_SCOPE = """
            knowledge_client_id = ? AND marketplace_code = ?
            AND knowledge_project_id IS NOT DISTINCT FROM ?::uuid AND knowledge_key = ?
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public PolicyKnowledgeStore(JdbcTemplate jdbc, TransactionTemplate transactions, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
    }

    record Revision(long id, String hash) { }

    public record Citation(long chunkId, long documentId, String documentKey, int version, Topic topic, Domain domain,
                           Authority authority, Disposition disposition, String sourceReference, String sourceHash,
                           String title, String section, String quote) { }

    record Chunk(Citation reference, String content, String contentHash, int candidateCount) { }

    public enum Status { READY, CONFLICT, ABSTAINED, UNAVAILABLE }

    public record Reading(Status status, Topic topic, List<Citation> citations) {
        public Reading {
            citations = List.copyOf(citations);
        }
    }

    Revision existing(Scope scope, Fixture fixture) {
        return jdbc.query("SELECT id, source_hash FROM policy_document WHERE " + EXACT_SCOPE + " AND version = ?",
                (rs, row) -> new Revision(rs.getLong("id"), rs.getString("source_hash")),
                scope.tenant(), scope.marketplace(), scope.project(), fixture.id(), PolicyKnowledge.versionKey(fixture.version()))
                .stream().findFirst().orElse(null);
    }

    void lockActiveTenant(Scope scope) {
        if (jdbc.queryForList("SELECT id FROM client WHERE active AND id = ? FOR UPDATE", scope.tenant()).isEmpty()) {
            throw new AccessDeniedException("Knowledge tenant is unavailable");
        }
        if (scope.project() != null && jdbc.queryForList(
                "SELECT id FROM workspace_project WHERE enabled AND id = ? AND client_id = ? FOR SHARE",
                scope.project(), scope.tenant()).isEmpty()) {
            throw new AccessDeniedException("Knowledge project is unavailable");
        }
    }

    long insert(Scope scope, Fixture fixture, String file, String sourceHash, String pipeline) {
        String version = PolicyKnowledge.versionKey(fixture.version());
        if (fixture.approval() == Approval.APPROVED) {
            if (!jdbc.queryForList("SELECT id FROM policy_document WHERE " + EXACT_SCOPE
                            + " AND knowledge_approval = 'APPROVED' AND (version > ? OR knowledge_effective_on > ?)",
                    scope.tenant(), scope.marketplace(), scope.project(), fixture.id(), version, fixture.effectiveOn()).isEmpty()) {
                throw new IllegalArgumentException("An approved knowledge revision is newer");
            }
            jdbc.update("UPDATE policy_document SET knowledge_retired_on = ?, updated_at = now() WHERE " + EXACT_SCOPE
                            + " AND knowledge_approval = 'APPROVED' AND (knowledge_retired_on IS NULL OR knowledge_retired_on > ?)",
                    fixture.effectiveOn(), scope.tenant(), scope.marketplace(), scope.project(), fixture.id(), fixture.effectiveOn());
        }
        return jdbc.queryForObject("""
                INSERT INTO policy_document
                    (marketplace_code, source_file, title, url, fetched_at, version, source_hash, pipeline_version,
                     knowledge_client_id, knowledge_project_id, knowledge_key, knowledge_domain, knowledge_authority,
                     knowledge_approval, knowledge_reviewer, knowledge_effective_on, knowledge_expires_on, knowledge_topic,
                     knowledge_product, knowledge_disposition, knowledge_brand_key)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, scope.marketplace(), file, fixture.title(), fixture.sourceReference(), today(), version, sourceHash,
                pipeline, scope.tenant(), scope.project(), fixture.id(), fixture.domain().name(), Authority.SYNTHETIC_FIXTURE.name(),
                fixture.approval().name(), fixture.reviewer(), fixture.effectiveOn(), fixture.expiresOn(), fixture.topic().name(),
                fixture.product(), fixture.disposition().name(), PolicyKnowledge.brandKey(fixture.brand()));
    }

    boolean retire(Scope scope, String key, int version) {
        return transactions.execute(ignored -> {
            lockActiveTenant(scope);
            LocalDate day = today();
            return jdbc.update("UPDATE policy_document SET knowledge_retired_on = ?, updated_at = now() WHERE " + EXACT_SCOPE
                            + " AND version = ? AND (knowledge_retired_on IS NULL OR knowledge_retired_on > ?)",
                    day, scope.tenant(), scope.marketplace(), scope.project(), PolicyKnowledge.token(key),
                    PolicyKnowledge.versionKey(version), day) == 1;
        });
    }

    /** A read uses one live statement snapshot. No knowledge is cached or sent to an embedding or language provider. */
    public Reading read(Scope scope, String product, Topic topic) {
        return read(scope, product, topic, null);
    }

    public Reading read(Scope scope, String product, Topic topic, String verifiedBrand) {
        return transactions.execute(ignored -> {
            jdbc.execute("SET LOCAL statement_timeout = '600ms'");
            List<Chunk> chunks = eligible(scope, product, topic, today(), PolicyKnowledge.brandKey(verifiedBrand));
            if (chunks.isEmpty() || chunks.getFirst().candidateCount() > MAX_CANDIDATES
                    || chunks.stream().anyMatch(chunk -> !valid(chunk))) {
                return new Reading(Status.ABSTAINED, topic, List.of());
            }
            boolean accepted = chunks.stream().anyMatch(c -> c.reference().disposition() == Disposition.ACCEPTED_IN_CASE);
            boolean rejected = chunks.stream().anyMatch(c -> c.reference().disposition() == Disposition.REJECTED_IN_CASE);
            if (accepted && rejected) {
                return new Reading(Status.CONFLICT, topic, List.of(
                        firstWithDisposition(chunks, Disposition.ACCEPTED_IN_CASE),
                        firstWithDisposition(chunks, Disposition.REJECTED_IN_CASE)));
            }
            return new Reading(Status.READY, topic, chunks.stream().limit(TOP_K).map(Chunk::reference).toList());
        });
    }

    List<Chunk> eligible(Scope scope, String product, Topic topic, LocalDate day, String brandKey) {
        return jdbc.query("""
                WITH candidates AS MATERIALIZED (
                    SELECT d.* FROM policy_document d JOIN client t ON t.id = d.knowledge_client_id AND t.active
                    WHERE d.knowledge_client_id = ? AND d.marketplace_code = ? AND d.knowledge_topic = ?
                      AND (d.knowledge_project_id IS NULL OR (d.knowledge_project_id = ? AND EXISTS (
                          SELECT 1 FROM workspace_project p WHERE p.id = d.knowledge_project_id
                          AND p.client_id = d.knowledge_client_id AND p.enabled)))
                      AND (d.knowledge_product IS NULL OR d.knowledge_product = ?)
                      AND (d.knowledge_brand_key IS NULL OR d.knowledge_brand_key = ?)
                      AND d.knowledge_approval = 'APPROVED'
                      AND d.knowledge_authority IN ('APPROVED_INTERNAL_SOP', 'REVIEWED_HISTORICAL_CASE', 'SYNTHETIC_FIXTURE')
                      AND d.knowledge_effective_on <= ?
                      AND (d.knowledge_expires_on IS NULL OR d.knowledge_expires_on > ?)
                      AND (d.knowledge_retired_on IS NULL OR d.knowledge_retired_on > ?)
                    LIMIT ?
                )
                SELECT d.id AS document_id, d.knowledge_key, d.version, d.knowledge_domain, d.knowledge_authority,
                       d.knowledge_disposition, d.url, d.source_hash, d.title, c.id AS chunk_id, c.section_path, c.content, c.content_hash,
                       (SELECT count(*) FROM candidates) AS candidate_count
                FROM candidates d
                CROSS JOIN LATERAL (
                    SELECT chunk.id, chunk.section_path, chunk.content, chunk.content_hash,
                           ts_rank(to_tsvector('simple', chunk.content), websearch_to_tsquery('simple', ?)) AS rank
                    FROM policy_chunk chunk WHERE chunk.document_id = d.id AND chunk.marketplace_code = d.marketplace_code
                    ORDER BY CASE WHEN d.knowledge_disposition <> 'CHECK'
                                      AND chunk.section_path = d.title || ' > Review decision' THEN 0 ELSE 1 END,
                             rank DESC, chunk.ordinal
                    LIMIT 1
                ) c
                ORDER BY CASE d.knowledge_authority WHEN 'APPROVED_INTERNAL_SOP' THEN 0 WHEN 'REVIEWED_HISTORICAL_CASE' THEN 1 ELSE 2 END,
                         d.knowledge_project_id IS NOT NULL DESC, d.knowledge_product IS NOT NULL DESC,
                         d.knowledge_brand_key IS NOT NULL DESC, c.rank DESC, d.id
                """, (rs, row) -> {
                    String content = rs.getString("content");
                    int length = content.offsetByCodePoints(0, Math.min(QUOTE_CHARS, content.codePointCount(0, content.length())));
                    var citation = new Citation(rs.getLong("chunk_id"), rs.getLong("document_id"), rs.getString("knowledge_key"),
                            Integer.parseInt(rs.getString("version")), topic, Domain.valueOf(rs.getString("knowledge_domain")),
                            Authority.valueOf(rs.getString("knowledge_authority")), Disposition.valueOf(rs.getString("knowledge_disposition")),
                            rs.getString("url"), rs.getString("source_hash"), rs.getString("title"), rs.getString("section_path"),
                            content.substring(0, length));
                    return new Chunk(citation, content, rs.getString("content_hash"), rs.getInt("candidate_count"));
                }, scope.tenant(), scope.marketplace(), topic.name(), scope.project(), product, brandKey, day, day, day, MAX_CANDIDATES + 1,
                topic.terms);
    }

    /** Exact citation identity and span, evaluated against the eligible chunks from the same retrieval snapshot. */
    static boolean accepts(Citation citation, List<Chunk> retrieved) {
        return citation != null && citation.quote() != null && retrieved.stream().anyMatch(chunk ->
                citation.equals(chunk.reference()) && valid(chunk));
    }

    private static boolean valid(Chunk chunk) {
        Citation c = chunk.reference();
        return c.chunkId() > 0 && c.documentId() > 0 && c.version() > 0 && c.sourceHash().matches("[0-9a-f]{64}")
                && (c.authority() != Authority.SYNTHETIC_FIXTURE || c.sourceReference().equals("fixture:" + c.documentKey()))
                && chunk.contentHash().equals(PolicyIngestService.sha256(chunk.content().getBytes(StandardCharsets.UTF_8)))
                && CitationVerifier.matchesSpan(chunk.content(), c.quote(), 0, c.quote().length());
    }

    private static Citation firstWithDisposition(List<Chunk> chunks, Disposition disposition) {
        return chunks.stream().map(Chunk::reference).filter(c -> c.disposition() == disposition).findFirst().orElseThrow();
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC));
    }
}
