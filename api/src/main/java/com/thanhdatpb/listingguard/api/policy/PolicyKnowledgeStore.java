package com.thanhdatpb.listingguard.api.policy;

import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Approval;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Authority;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Disposition;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Domain;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Fixture;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Retrieval;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Scope;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.rag.analysis.CitationVerifier;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Metadata-scoped access to the same document and chunk tables used by the policy analyzer. Eligibility is decided first and
 * is the same in every {@link Retrieval} mode; the mode only orders what is eligible (AI-KB02).
 */
@Repository
public class PolicyKnowledgeStore {
    public static final int TOP_K = 3;
    private static final int MAX_CANDIDATES = 40;
    private static final int QUOTE_CHARS = 240;
    /** The constant of reciprocal rank fusion (Cormack, Clarke and Büttcher, 2009), as in {@link HybridPolicyBenchmark}. */
    private static final int RRF_CONSTANT = 60;
    private static final String EXACT_SCOPE = """
            knowledge_client_id = ? AND marketplace_code = ?
            AND knowledge_project_id IS NOT DISTINCT FROM ?::uuid AND knowledge_key = ?
            """;
    /** The documents this caller may see today, one more than the limit so that too many is seen. */
    private static final String CANDIDATES = """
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
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final KnowledgeVectors vectors;

    public PolicyKnowledgeStore(JdbcTemplate jdbc, TransactionTemplate transactions, Clock clock, KnowledgeVectors vectors) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
        this.vectors = vectors;
    }

    record Revision(long id, String hash) { }

    public record Citation(long chunkId, long documentId, String documentKey, int version, Topic topic, Domain domain,
                           Authority authority, Disposition disposition, String sourceReference, String sourceHash,
                           String title, String section, String quote) { }

    record Chunk(Citation reference, String content, String contentHash, int candidateCount) { }

    /** One chunk of an eligible document with both scores; {@code similarity} is null without a current vector of the model. */
    record Scored(Chunk chunk, int ordinal, boolean project, boolean product, boolean brand, double lexical, Double similarity) { }

    public enum Status { READY, CONFLICT, ABSTAINED, UNAVAILABLE }

    /**
     * {@code retrieval} is the ranking that was used: LEXICAL too when another one was asked for and could not be done. A text that several eligible documents
     * hold is cited once (AI-KB03); {@code sameText} names the others, by the chunk id of the citation they repeat.
     */
    public record Reading(Status status, Topic topic, List<Citation> citations, Retrieval retrieval, Map<Long, List<Citation>> sameText) {
        public Reading {
            citations = List.copyOf(citations);
            sameText = Map.copyOf(sameText);
        }

        public Reading(Status status, Topic topic, List<Citation> citations, Retrieval retrieval) {
            this(status, topic, citations, retrieval, Map.of());
        }

        public Reading(Status status, Topic topic, List<Citation> citations) {
            this(status, topic, citations, Retrieval.LEXICAL);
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

    /** Writes the vectors the tenant's knowledge does not have yet; needs the AI sidecar. */
    int index(UUID tenant) {
        // else a mistyped tenant answers 0, which reads as nothing missing
        if (jdbc.queryForList("SELECT id FROM client WHERE active AND id = ?", tenant).isEmpty()) {
            throw new AccessDeniedException("Knowledge tenant is unavailable");
        }
        return vectors.index(tenant);
    }

    int missingVectors(UUID tenant) {
        return vectors.missing(tenant);
    }

    void indexQuietly(UUID tenant) {
        vectors.indexQuietly(tenant);
    }

    /**
     * A read uses one live transaction. Knowledge is not cached and is sent to no language or remote embedding provider; for
     * SEMANTIC and HYBRID the local sidecar embeds a question the server writes from the topic and the product token.
     */
    public Reading read(Scope scope, String product, Topic topic) {
        return read(scope, product, topic, null);
    }

    public Reading read(Scope scope, String product, Topic topic, String verifiedBrand) {
        // made before the transaction, so no connection waits for the sidecar
        float[] question = vectors.question(topic.question + (PolicyKnowledge.isToken(product) ? " Product: " + product : ""));
        return transactions.execute(ignored -> {
            jdbc.execute("SET LOCAL statement_timeout = '600ms'");
            LocalDate day = today();
            String brandKey = PolicyKnowledge.brandKey(verifiedBrand);
            List<Scored> scored = question == null ? List.of() : scored(scope, product, topic, day, brandKey, question);
            // a chunk without a vector of this model cannot be compared, so the whole read is lexical
            boolean comparable = !scored.isEmpty() && scored.stream().allMatch(row -> row.similarity() != null);
            Retrieval retrieval = comparable ? vectors.mode() : Retrieval.LEXICAL;
            List<Chunk> chunks = comparable ? ranked(scored, retrieval) : eligible(scope, product, topic, day, brandKey);
            if (chunks.isEmpty() || chunks.getFirst().candidateCount() > MAX_CANDIDATES
                    || chunks.stream().anyMatch(chunk -> !valid(chunk))) {
                return new Reading(Status.ABSTAINED, topic, List.of(), retrieval);
            }
            boolean accepted = chunks.stream().anyMatch(c -> c.reference().disposition() == Disposition.ACCEPTED_IN_CASE);
            boolean rejected = chunks.stream().anyMatch(c -> c.reference().disposition() == Disposition.REJECTED_IN_CASE);
            if (accepted && rejected) {
                return new Reading(Status.CONFLICT, topic, List.of(
                        firstWithDisposition(chunks, Disposition.ACCEPTED_IN_CASE),
                        firstWithDisposition(chunks, Disposition.REJECTED_IN_CASE)), retrieval);
            }
            return once(topic, chunks, retrieval);
        });
    }

    /** The best {@value #TOP_K} texts of the ranking: a copy of a text takes no place of another one, and is named beside the one cited. */
    private static Reading once(Topic topic, List<Chunk> ranked, Retrieval retrieval) {
        Map<String, List<Citation>> texts = new LinkedHashMap<>();
        ranked.forEach(chunk -> texts.computeIfAbsent(chunk.contentHash() + chunk.reference().disposition(), key -> new ArrayList<>())
                .add(chunk.reference()));
        List<List<Citation>> best = texts.values().stream().limit(TOP_K).toList();
        Map<Long, List<Citation>> copies = best.stream().filter(group -> group.size() > 1)
                .collect(Collectors.toMap(group -> group.getFirst().chunkId(), group -> List.copyOf(group.subList(1, group.size()))));
        return new Reading(Status.READY, topic, best.stream().map(List::getFirst).toList(), retrieval, copies);
    }

    /** The eligible documents, one chunk each, in lexical order. */
    List<Chunk> eligible(Scope scope, String product, Topic topic, LocalDate day, String brandKey) {
        return jdbc.query(CANDIDATES + """
                SELECT d.id AS document_id, d.knowledge_key, d.version, d.knowledge_domain, d.knowledge_authority,
                       d.knowledge_disposition, d.url, d.source_hash, d.title, c.id AS chunk_id, c.section_path, c.content, c.content_hash,
                       (SELECT count(*) FROM candidates) AS candidate_count
                FROM candidates d
                CROSS JOIN LATERAL (
                    SELECT chunk.id, chunk.section_path, chunk.content, chunk.content_hash,
                           ts_rank(to_tsvector('simple', chunk.content), to_tsquery('simple', ?), 1) AS rank
                    FROM policy_chunk chunk WHERE chunk.document_id = d.id AND chunk.marketplace_code = d.marketplace_code
                    ORDER BY CASE WHEN d.knowledge_disposition <> 'CHECK'
                                      AND chunk.section_path = d.title || ' > Review decision' THEN 0 ELSE 1 END,
                             rank DESC, chunk.ordinal
                    LIMIT 1
                ) c
                ORDER BY CASE d.knowledge_authority WHEN 'APPROVED_INTERNAL_SOP' THEN 0 WHEN 'REVIEWED_HISTORICAL_CASE' THEN 1 ELSE 2 END,
                         d.knowledge_project_id IS NOT NULL DESC, d.knowledge_product IS NOT NULL DESC,
                         d.knowledge_brand_key IS NOT NULL DESC, c.rank DESC, d.id
                """, (rs, row) -> chunk(rs, topic), arguments(scope, product, topic, day, brandKey, topic.terms));
    }

    /** Every chunk of the eligible documents with its lexical rank and its similarity to the question. */
    private List<Scored> scored(Scope scope, String product, Topic topic, LocalDate day, String brandKey, float[] question) {
        return jdbc.query(CANDIDATES + """
                SELECT d.id AS document_id, d.knowledge_key, d.version, d.knowledge_domain, d.knowledge_authority,
                       d.knowledge_disposition, d.url, d.source_hash, d.title, c.id AS chunk_id, c.section_path, c.content, c.content_hash,
                       (SELECT count(*) FROM candidates) AS candidate_count, c.ordinal,
                       d.knowledge_project_id IS NOT NULL AS for_project, d.knowledge_product IS NOT NULL AS for_product,
                       d.knowledge_brand_key IS NOT NULL AS for_brand,
                       ts_rank(to_tsvector('simple', c.content), to_tsquery('simple', ?), 1) AS rank,
                       1 - (v.embedding <=> ?::vector) AS similarity
                FROM candidates d
                JOIN policy_chunk c ON c.document_id = d.id AND c.marketplace_code = d.marketplace_code
                LEFT JOIN knowledge_chunk_vector v ON v.chunk_id = c.id AND v.model_id = ? AND v.content_hash = c.content_hash
                """, (rs, row) -> new Scored(chunk(rs, topic), rs.getInt("ordinal"), rs.getBoolean("for_project"),
                        rs.getBoolean("for_product"), rs.getBoolean("for_brand"), rs.getDouble("rank"),
                        rs.getObject("similarity", Double.class)),
                arguments(scope, product, topic, day, brandKey, topic.terms, PolicyRepository.vectorLiteral(question), vectors.model()));
    }

    private static Object[] arguments(Scope scope, String product, Topic topic, LocalDate day, String brandKey, Object... ranking) {
        List<Object> arguments = new ArrayList<>(Arrays.<Object>asList(scope.tenant(), scope.marketplace(), topic.name(),
                scope.project(), product, brandKey, day, day, day, MAX_CANDIDATES + 1));
        Collections.addAll(arguments, ranking);
        return arguments.toArray();
    }

    private static Chunk chunk(ResultSet rs, Topic topic) throws SQLException {
        String content = rs.getString("content");
        int length = content.offsetByCodePoints(0, Math.min(QUOTE_CHARS, content.codePointCount(0, content.length())));
        var citation = new Citation(rs.getLong("chunk_id"), rs.getLong("document_id"), rs.getString("knowledge_key"),
                Integer.parseInt(rs.getString("version")), topic, Domain.valueOf(rs.getString("knowledge_domain")),
                Authority.valueOf(rs.getString("knowledge_authority")), Disposition.valueOf(rs.getString("knowledge_disposition")),
                rs.getString("url"), rs.getString("source_hash"), rs.getString("title"), rs.getString("section_path"),
                content.substring(0, length));
        return new Chunk(citation, content, rs.getString("content_hash"), rs.getInt("candidate_count"));
    }

    /**
     * One chunk per document, and the documents in order. As in the lexical order, authority and then project, product and brand
     * knowledge come first; within them the similarity (SEMANTIC) or the reciprocal rank fusion of the lexical and the semantic
     * rank (HYBRID) decides, then the document id. Every row needs a similarity.
     */
    static List<Chunk> ranked(List<Scored> rows, Retrieval mode) {
        List<Scored> documents = rows.stream()
                .collect(Collectors.groupingBy(row -> row.chunk().reference().documentId(), LinkedHashMap::new, Collectors.toList()))
                .values().stream().map(chunks -> document(chunks, mode)).toList();
        ToDoubleFunction<Scored> score = score(documents, mode);
        return documents.stream()
                .sorted(Comparator.<Scored>comparingInt(row -> tier(row.chunk().reference().authority()))
                        .thenComparing(Scored::project, Comparator.reverseOrder())
                        .thenComparing(Scored::product, Comparator.reverseOrder())
                        .thenComparing(Scored::brand, Comparator.reverseOrder())
                        .thenComparingDouble(row -> -score.applyAsDouble(row))
                        .thenComparingLong(row -> row.chunk().reference().documentId()))
                .map(Scored::chunk).toList();
    }

    /**
     * One document: the chunk that is cited (as the lexical query does: the review decision of a case that has one, then the
     * best score, then the first chunk) with the best of each score among the chunks it is chosen from, so that HYBRID fuses
     * the two ranks of the document and not those of one chunk.
     */
    private static Scored document(List<Scored> chunks, Retrieval mode) {
        Citation reference = chunks.getFirst().chunk().reference();
        List<Scored> decisions = reference.disposition() == Disposition.CHECK ? List.of() : chunks.stream()
                .filter(row -> row.chunk().reference().section().equals(reference.title() + " > Review decision")).toList();
        List<Scored> pool = decisions.isEmpty() ? chunks : decisions;
        ToDoubleFunction<Scored> score = score(pool, mode);
        Scored cited = pool.stream()
                .min(Comparator.<Scored>comparingDouble(row -> -score.applyAsDouble(row)).thenComparingInt(Scored::ordinal))
                .orElseThrow();
        return new Scored(cited.chunk(), cited.ordinal(), cited.project(), cited.product(), cited.brand(),
                pool.stream().mapToDouble(Scored::lexical).max().orElseThrow(),
                pool.stream().mapToDouble(Scored::similarity).max().orElseThrow());
    }

    private static ToDoubleFunction<Scored> score(List<Scored> rows, Retrieval mode) {
        if (mode == Retrieval.SEMANTIC) {
            return Scored::similarity;
        }
        return row -> 1.0 / (RRF_CONSTANT + rank(rows, Scored::lexical, row))
                + 1.0 / (RRF_CONSTANT + rank(rows, Scored::similarity, row));
    }

    /** 1 + the rows strictly ahead, so rows without any lexical match share a rank instead of being ordered by chance. */
    private static long rank(List<Scored> rows, ToDoubleFunction<Scored> by, Scored row) {
        double own = by.applyAsDouble(row);
        return 1 + rows.stream().filter(other -> by.applyAsDouble(other) > own).count();
    }

    private static int tier(Authority authority) {
        return switch (authority) {
            case APPROVED_INTERNAL_SOP -> 0;
            case REVIEWED_HISTORICAL_CASE -> 1;
            default -> 2;
        };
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
