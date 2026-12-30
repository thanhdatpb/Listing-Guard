package com.thanhdatpb.listingguard.api.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.image.sidecar.SidecarUnavailableException;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingException;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingProvider;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The 384-dimension embeddings of the AI sidecar (ADR-081), for the listing workspace. The model and its revision are
 * fixed here and in {@code ai-sidecar/app/models.py}; a sidecar that answers with another one is refused, so vectors of
 * two models are never mixed. Each request is made once.
 */
public final class SidecarEmbeddingProvider implements EmbeddingProvider {

    static final String MODEL = "sentence-transformers/all-MiniLM-L6-v2@1110a243fdf4706b3f48f1d95db1a4f5529b4d41";
    static final int DIMENSIONS = 384;
    static final int MAX_TEXTS_PER_CALL = 64;
    public static final int MAX_TEXT_CHARS = 8_000;

    private final ObjectMapper json = new ObjectMapper();
    private final SidecarClient client;
    private final Duration timeout;

    public SidecarEmbeddingProvider(SidecarClient client, Duration timeout) {
        this.client = client;
        this.timeout = timeout;
    }

    @Override
    public String modelId() {
        return "sidecar:" + MODEL + ":" + DIMENSIONS;
    }

    @Override
    public int dimensions() {
        return DIMENSIONS;
    }

    public SidecarState state() {
        return client.state("embed");
    }

    /** The model embeds documents and queries alike, so {@code kind} changes nothing. */
    @Override
    public List<float[]> embed(List<String> texts, Kind kind) {
        for (String text : texts) {
            if (text == null || text.isBlank() || text.codePointCount(0, text.length()) > MAX_TEXT_CHARS) {
                throw new EmbeddingException("A text to embed must have 1 to " + MAX_TEXT_CHARS + " characters");
            }
        }
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += MAX_TEXTS_PER_CALL) {
            vectors.addAll(call(texts.subList(from, Math.min(from + MAX_TEXTS_PER_CALL, texts.size()))));
        }
        return vectors;
    }

    private List<float[]> call(List<String> batch) {
        ObjectNode body = json.createObjectNode();
        ArrayNode array = body.putArray("texts");
        batch.forEach(array::add);
        try {
            return parse(client.post("/internal/embed", "application/json",
                    body.toString().getBytes(StandardCharsets.UTF_8), timeout), batch.size());
        } catch (SidecarUnavailableException e) {
            throw new EmbeddingException(e.getMessage());
        }
    }

    private static List<float[]> parse(JsonNode answer, int expected) {
        JsonNode found = answer.path("vectors");
        if (!MODEL.equals(answer.path("model").asText()) || answer.path("dims").asInt() != DIMENSIONS
                || !found.isArray() || found.size() != expected) {
            throw bad();
        }
        List<float[]> vectors = new ArrayList<>(expected);
        for (JsonNode values : found) {
            if (!values.isArray() || values.size() != DIMENSIONS) {
                throw bad();
            }
            float[] vector = new float[DIMENSIONS];
            for (int i = 0; i < DIMENSIONS; i++) {
                JsonNode value = values.get(i);
                if (!value.isNumber() || !Float.isFinite((float) value.asDouble())) {
                    throw bad();
                }
                vector[i] = (float) value.asDouble();
            }
            vectors.add(vector);
        }
        return vectors;
    }

    private static EmbeddingException bad() {
        return new EmbeddingException(new SidecarUnavailableException(SidecarUnavailableException.Reason.BAD_ANSWER).getMessage());
    }
}
