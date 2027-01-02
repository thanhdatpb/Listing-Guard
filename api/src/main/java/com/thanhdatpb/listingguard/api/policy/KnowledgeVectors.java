package com.thanhdatpb.listingguard.api.policy;

import com.thanhdatpb.listingguard.api.ai.SidecarEmbeddingProvider;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Retrieval;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingException;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingProvider;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The vectors of reviewed knowledge chunks (AI-KB02) and the ranking the deployment asks for. The vectors come from the local
 * AI sidecar only, never from a remote provider, and are stored apart from the 768-dimension vectors of the policy corpus.
 * Without a sidecar, or when it does not answer in time, a read ranks lexically.
 */
@Component
class KnowledgeVectors {
    /** A read waits this long for the vector of its question; the advisory it serves has only a few seconds in all. */
    private static final Duration QUESTION_TIMEOUT = Duration.ofSeconds(1);
    /** A question that was not answered makes reads lexical for a while: one advisory asks several in a row and has a few seconds. */
    private static final Duration PAUSE_AFTER_FAILURE = Duration.ofSeconds(5);
    private static final int DIMENSIONS = 384;
    private static final int CHUNKS_PER_RUN = 2_000;
    /** Chunks embedded and written together: a run that fails keeps the batches before. */
    private static final int BATCH = 64;
    /** The vectors of questions kept; a question is a topic and a product token, written by the server, with no tenant in it. */
    private static final int QUESTIONS_KEPT = 128;
    /** The chunks of one tenant that have no vector of the model for the text they hold now. */
    private static final String MISSING = """
            FROM policy_chunk c JOIN policy_document d ON d.id = c.document_id
            WHERE d.knowledge_client_id = ? AND NOT EXISTS (
                SELECT 1 FROM knowledge_chunk_vector v
                WHERE v.chunk_id = c.id AND v.model_id = ? AND v.content_hash = c.content_hash)
            """;

    private static final Logger log = LoggerFactory.getLogger(KnowledgeVectors.class);

    private final JdbcTemplate jdbc;
    private final Retrieval mode;
    private final EmbeddingProvider questions;
    private final EmbeddingProvider documents;
    private volatile long pausedUntil = System.nanoTime();
    private final Map<String, float[]> asked = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, float[]> eldest) {
            return size() > QUESTIONS_KEPT;
        }
    });

    @Autowired
    KnowledgeVectors(JdbcTemplate jdbc, ObjectProvider<SidecarClient> sidecar,
                     @Qualifier("sidecarEmbeddingProvider") ObjectProvider<SidecarEmbeddingProvider> documents,
                     @Value("${listing-guard.policies.knowledge.retrieval:LEXICAL}") Retrieval mode) {
        this(jdbc, mode, Optional.ofNullable(sidecar.getIfAvailable())
                        .<EmbeddingProvider>map(client -> new SidecarEmbeddingProvider(client, QUESTION_TIMEOUT)).orElse(null),
                documents.getIfAvailable());
    }

    /** Both providers are null without a sidecar; they are one model, asked with a short and with the ingestion deadline. */
    KnowledgeVectors(JdbcTemplate jdbc, Retrieval mode, EmbeddingProvider questions, EmbeddingProvider documents) {
        if (documents != null && documents.dimensions() != DIMENSIONS
                || questions != null && (documents == null || !questions.modelId().equals(documents.modelId()))) {
            throw new IllegalArgumentException("Knowledge vectors need one " + DIMENSIONS + "-dimension model");
        }
        this.jdbc = jdbc;
        // an empty setting binds to null
        this.mode = Objects.requireNonNullElse(mode, Retrieval.LEXICAL);
        this.questions = questions;
        this.documents = documents;
        if (this.mode != Retrieval.LEXICAL && questions == null) {
            log.warn("Knowledge retrieval is {} but no AI sidecar is configured: reads rank lexically", this.mode);
        }
    }

    Retrieval mode() {
        return mode;
    }

    /** The model the stored vectors must come from to be compared with a question. */
    String model() {
        return documents.modelId();
    }

    /** The vector of a server-written question, or null when the read has to rank lexically. One model, so a question is asked of it once. */
    float[] question(String text) {
        if (mode == Retrieval.LEXICAL || questions == null) {
            return null;
        }
        float[] known = asked.get(text);
        if (known != null) {
            return known;
        }
        if (System.nanoTime() - pausedUntil < 0) {
            return null;
        }
        try {
            float[] vector = questions.embed(text, EmbeddingProvider.Kind.QUERY);
            asked.put(text, vector);
            return vector;
        } catch (EmbeddingException e) {
            pausedUntil = System.nanoTime() + PAUSE_AFTER_FAILURE.toNanos();
            log.warn("Knowledge retrieval is lexical for {} s: {}", PAUSE_AFTER_FAILURE.toSeconds(), e.getMessage());
            return null;
        }
    }

    /**
     * Writes the missing and stale vectors of one tenant's knowledge, at most {@value #CHUNKS_PER_RUN} a run, a batch at a time: a run that stops keeps what it
     * wrote, and the next one goes on from there.
     */
    int index(UUID tenant) {
        if (documents == null) {
            throw new IllegalStateException("Knowledge vectors need the AI sidecar (listing-guard.ai.sidecar.base-url)");
        }
        record Missing(long id, String text, String hash) { }
        List<Missing> missing = jdbc.query("SELECT c.id, c.section_path, c.content, c.content_hash " + MISSING + " ORDER BY c.id LIMIT ?",
                (rs, row) -> new Missing(rs.getLong("id"), embedded(rs.getString("section_path") + "\n" + rs.getString("content")),
                        rs.getString("content_hash")), tenant, model(), CHUNKS_PER_RUN);
        for (int from = 0; from < missing.size(); from += BATCH) {
            List<Missing> batch = missing.subList(from, Math.min(from + BATCH, missing.size()));
            List<float[]> vectors = documents.embed(batch.stream().map(Missing::text).toList(), EmbeddingProvider.Kind.DOCUMENT);
            if (vectors.size() != batch.size()) {
                throw new EmbeddingException("The embedding provider answered " + vectors.size() + " of " + batch.size() + " chunks");
            }
            List<Object[]> rows = new ArrayList<>(batch.size());
            for (int i = 0; i < batch.size(); i++) {
                rows.add(new Object[] {batch.get(i).id(), model(), batch.get(i).hash(), PolicyRepository.vectorLiteral(vectors.get(i))});
            }
            jdbc.batchUpdate("""
                    INSERT INTO knowledge_chunk_vector (chunk_id, model_id, content_hash, embedding) VALUES (?, ?, ?, ?::vector)
                    ON CONFLICT (chunk_id, model_id) DO UPDATE SET content_hash = EXCLUDED.content_hash, embedding = EXCLUDED.embedding
                    """, rows);
        }
        return missing.size();
    }

    /** The chunks of one tenant still without a current vector of the model, after a run. */
    int missing(UUID tenant) {
        return jdbc.queryForObject("SELECT count(*) " + MISSING, Integer.class, tenant, model());
    }

    /**
     * What is embedded of a chunk. The provider refuses a longer text and with it the whole run, and the model reads only the
     * first 256 word pieces anyway. The stored checksum stays that of the whole chunk.
     */
    private static String embedded(String text) {
        int length = Math.min(SidecarEmbeddingProvider.MAX_TEXT_CHARS, text.codePointCount(0, text.length()));
        return text.substring(0, text.offsetByCodePoints(0, length));
    }

    /** After an ingestion. A failure is only logged: a document without a vector makes the reads that need it lexical. */
    void indexQuietly(UUID tenant) {
        if (mode == Retrieval.LEXICAL || documents == null) {
            return;
        }
        try {
            index(tenant);
        } catch (EmbeddingException | DataAccessException e) {
            log.warn("Knowledge vectors were not made ({}); run --knowledge-index", e.getClass().getSimpleName());
        }
    }
}
