package com.thanhdatpb.listingguard.api.workspace.duplicates;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.ai.SidecarEmbeddingProvider;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingException;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingProvider;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Keeps the vectors of the stored listings up to date (ADR-082 §3.2). It never runs while a listing is saved: a save changes {@code content_hash}, which puts
 * the listing in the partial index of what is left to do, and {@link #work()} (the background job, or a test by hand) embeds it later. Writing a vector changes
 * no {@code version}, no {@code updated_at} and no history, and is skipped for a listing that changed again meanwhile (it stays on the list). No text, no
 * vector and no sidecar answer is ever logged.
 */
public class DuplicateIndex {

    private static final Logger log = LoggerFactory.getLogger(DuplicateIndex.class);

    private record Candidate(UUID id, UUID clientId, String contentHash, String fields, String inputHash, String model, boolean hasVector) {
    }

    private record Prepared(Candidate candidate, String paragraph, String inputHash) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final EmbeddingProvider provider;
    private final DuplicateProperties properties;
    private final Clock clock;

    public DuplicateIndex(JdbcTemplate jdbc, ObjectMapper json, EmbeddingProvider provider, DuplicateProperties properties, Clock clock) {
        if (provider.dimensions() != 384) {
            throw new IllegalArgumentException("The vectors of the listings have 384 dimensions (V80)");
        }
        this.jdbc = jdbc;
        this.json = json;
        this.provider = provider;
        this.properties = properties;
        this.clock = clock;
    }

    /** The model whose vectors are compared; the vectors of another model are made again and never read. */
    public String model() {
        return provider.modelId();
    }

    /**
     * Brings up to {@code batch-size} listings up to date: first the ones whose text changed since their vector was made (or that have none), then, when none
     * is left, the ones whose vector is of another model. Returns how many listings it touched; 0 when nothing is left to do or when the sidecar did not answer.
     */
    public int work() {
        List<Candidate> found = candidates("deleted_at IS NULL AND embedding_source_hash IS DISTINCT FROM content_hash", "ORDER BY updated_at, id");
        if (found.isEmpty()) {
            found = jdbc.query(select("deleted_at IS NULL AND content_embedding IS NOT NULL AND embedding_model IS DISTINCT FROM ?", ""),
                    (rs, n) -> candidate(rs), model(), properties.batchSize());
        }
        if (found.isEmpty()) {
            return 0;
        }
        Map<UUID, List<String>> pictures = pictureTexts(found);
        List<Prepared> prepared = new ArrayList<>(found.size());
        List<Prepared> toEmbed = new ArrayList<>();
        int touched = 0;
        for (Candidate candidate : found) {
            String paragraph = DuplicateText.paragraph(parse(candidate.fields()), pictures.get(candidate.id()));
            Prepared item = new Prepared(candidate, paragraph, DuplicateText.hash(paragraph));
            prepared.add(item);
            if (paragraph.isEmpty()) {
                // nothing to compare: no vector, and the listing is not asked for again until its text changes
                touched += write(item, null);
            } else if (item.inputHash().equals(candidate.inputHash()) && candidate.hasVector() && model().equals(candidate.model())) {
                // the listing changed, its paragraph did not: the vector it has is still the right one
                touched += jdbc.update("UPDATE workspace_listing SET embedding_source_hash = ? WHERE id = ? AND client_id = ? AND content_hash = ? AND deleted_at IS NULL",
                        candidate.contentHash(), candidate.id(), candidate.clientId(), candidate.contentHash());
            } else {
                toEmbed.add(item);
            }
        }
        // a sidecar told to leave out the embeddings is not asked (ADR-133): the listings stay on the list until one loads them
        if (!toEmbed.isEmpty() && !(provider instanceof SidecarEmbeddingProvider sidecar && sidecar.state() == SidecarState.OFF)) {
            List<float[]> vectors;
            try {
                vectors = provider.embed(toEmbed.stream().map(Prepared::paragraph).toList(), EmbeddingProvider.Kind.DOCUMENT);
            } catch (EmbeddingException e) {
                // not ready, slow or wrong: the listings stay on the list and the job tries again later
                log.warn("Listing vectors: the AI sidecar did not embed {} listings", toEmbed.size());
                return touched;
            }
            for (int i = 0; i < toEmbed.size(); i++) {
                touched += write(toEmbed.get(i), vectors.get(i));
            }
        }
        return touched;
    }

    /** Works until nothing is left (or the sidecar stops answering), in the caller's thread. For a test and for the admin job. */
    public int drain() {
        int total = 0;
        int worked;
        while ((worked = work()) > 0) {
            total += worked;
        }
        return total;
    }

    /** Whether any listing is still waiting for a vector. */
    public boolean pending() {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM workspace_listing WHERE deleted_at IS NULL AND embedding_source_hash IS DISTINCT FROM content_hash)",
                Boolean.class));
    }

    /** The text on a picture of a listing changed: its vector has to be made again. Writes no history; touches no other column. */
    public void markStale(UUID clientId, UUID listingId) {
        jdbc.update("UPDATE workspace_listing SET embedding_source_hash = NULL WHERE id = ? AND client_id = ? AND embedding_source_hash IS NOT NULL", listingId, clientId);
    }

    /**
     * Makes every vector again, whether the paragraph changed or not (the operator's command). The vectors that are there keep answering until the job replaces
     * them. {@code clientId} null: every client.
     */
    public int rebuild(UUID clientId) {
        return rebuild(jdbc, clientId);
    }

    /** The same, for the one-shot {@code admin} job, which has no sidecar and no job of its own: it only puts the listings back on the list. */
    public static int rebuild(JdbcTemplate jdbc, UUID clientId) {
        return clientId == null
                ? jdbc.update("UPDATE workspace_listing SET embedding_source_hash = NULL, embedding_input_hash = NULL WHERE deleted_at IS NULL")
                : jdbc.update("UPDATE workspace_listing SET embedding_source_hash = NULL, embedding_input_hash = NULL WHERE client_id = ? AND deleted_at IS NULL", clientId);
    }

    /** How many listings have a vector and how many wait for one, for the operator. {@code clientId} null: every client. */
    public static long[] status(JdbcTemplate jdbc, UUID clientId) {
        String where = clientId == null ? "deleted_at IS NULL" : "client_id = ? AND deleted_at IS NULL";
        Object[] args = clientId == null ? new Object[0] : new Object[]{clientId};
        return jdbc.queryForObject("SELECT count(*) FILTER (WHERE content_embedding IS NOT NULL), count(*) FILTER (WHERE embedding_source_hash IS DISTINCT FROM content_hash) "
                + "FROM workspace_listing WHERE " + where, (rs, n) -> new long[]{rs.getLong(1), rs.getLong(2)}, args);
    }

    // ------------------------------------------------------------------ the statements

    private static final String COLUMNS = "id, client_id, content_hash, fields::text AS fields_text, embedding_input_hash, embedding_model, content_embedding IS NOT NULL AS has_vector";

    private String select(String where, String order) {
        return "SELECT " + COLUMNS + " FROM workspace_listing WHERE " + where + " " + order + " LIMIT ?";
    }

    private List<Candidate> candidates(String where, String order) {
        return jdbc.query(select(where, order), (rs, n) -> candidate(rs), properties.batchSize());
    }

    private static Candidate candidate(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Candidate(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class), rs.getString("content_hash"), rs.getString("fields_text"),
                rs.getString("embedding_input_hash"), rs.getString("embedding_model"), rs.getBoolean("has_vector"));
    }

    private Map<UUID, List<String>> pictureTexts(List<Candidate> found) {
        UUID[] ids = found.stream().map(Candidate::id).toArray(UUID[]::new);
        Map<UUID, UUID> clients = new HashMap<>();
        found.forEach(candidate -> clients.put(candidate.id(), candidate.clientId()));
        Map<UUID, List<String>> texts = new LinkedHashMap<>();
        jdbc.query("SELECT listing_id, client_id, ocr_text FROM workspace_listing_asset WHERE listing_id = ANY (?) AND deleted_at IS NULL AND ocr_text IS NOT NULL "
                + "ORDER BY listing_id, position, id", rs -> {
            UUID listing = rs.getObject("listing_id", UUID.class);
            // the row of a picture must be of the client of its listing; the key of the table makes it so, and this keeps it so
            if (rs.getObject("client_id", UUID.class).equals(clients.get(listing))) {
                texts.computeIfAbsent(listing, key -> new ArrayList<>()).add(rs.getString("ocr_text"));
            }
        }, (Object) ids);
        return texts;
    }

    private int write(Prepared item, float[] vector) {
        Candidate candidate = item.candidate();
        return jdbc.update("UPDATE workspace_listing SET content_embedding = ?::vector, embedding_model = ?, embedding_input_hash = ?, embedding_source_hash = ?, embedded_at = ? "
                        + "WHERE id = ? AND client_id = ? AND content_hash = ? AND deleted_at IS NULL",
                vector == null ? null : literal(vector), vector == null ? null : model(), item.inputHash(), candidate.contentHash(),
                Timestamp.from(clock.instant()), candidate.id(), candidate.clientId(), candidate.contentHash());
    }

    private JsonNode parse(String fields) {
        try {
            return json.readTree(fields);
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /** The text form of a vector for a {@code ?::vector} parameter. */
    public static String literal(float[] vector) {
        StringBuilder text = new StringBuilder(vector.length * 9).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                text.append(',');
            }
            text.append(vector[i]);
        }
        return text.append(']').toString();
    }
}
