package com.thanhdatpb.listingguard.image.look;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.image.sidecar.SidecarUnavailableException;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * {@link PictureLooker} on {@code POST /internal/look} and {@code /internal/logo} of the AI sidecar. An answer of another list, or one that is not well formed, is no answer
 * ({@code NOT_READY}): a picture is never taken as looked at on it.
 */
public final class SidecarPictureLooker implements PictureLooker {

    private static final int MAX_OBJECTS = 100;
    private static final int MAX_PARTS = 100;
    /** The length of a vector of the pinned model; the columns of the database have the same (V112). */
    private static final int DIMENSIONS = 768;

    private final SidecarClient client;
    private final Duration timeout;

    public SidecarPictureLooker(SidecarClient client, Duration timeout) {
        this.client = client;
        this.timeout = timeout;
    }

    @Override
    public SidecarState state() {
        return client.state("look");
    }

    @Override
    public LookReading look(byte[] image) {
        return ask("/internal/look", image, SidecarPictureLooker::parse, LookReading::without);
    }

    @Override
    public LookReading lookWithVectors(byte[] image) {
        return ask("/internal/look?vectors=true", image, SidecarPictureLooker::parseWithVectors, LookReading::without);
    }

    @Override
    public LogoVector logo(byte[] image) {
        return ask("/internal/logo", image, SidecarPictureLooker::parseLogo, LogoVector::without);
    }

    private <T> T ask(String path, byte[] image, Function<JsonNode, T> parse, Function<LookReading.Status, T> without) {
        if (UploadedImage.inspect(image).isEmpty()) {
            return without.apply(LookReading.Status.REFUSED);
        }
        try {
            return parse.apply(client.postImage(path, image, timeout));
        } catch (SidecarUnavailableException e) {
            return without.apply(e.reason() == SidecarUnavailableException.Reason.REFUSED
                    ? LookReading.Status.REFUSED : LookReading.Status.NOT_READY);
        }
    }

    private static LookReading parseWithVectors(JsonNode answer) {
        LookReading seen = parse(answer);
        JsonNode parts = answer.path("parts");
        if (seen.status() != LookReading.Status.DONE || !parts.isArray() || parts.isEmpty() || parts.size() > MAX_PARTS) {
            return LookReading.without(LookReading.Status.NOT_READY);
        }
        List<float[]> vectors = new ArrayList<>(parts.size());
        for (JsonNode part : parts) {
            float[] vector = vector(answer.path("dims").asInt(), part.path("vector"));
            if (vector == null) {
                return LookReading.without(LookReading.Status.NOT_READY);
            }
            vectors.add(vector);
        }
        return new LookReading(seen.status(), seen.model(), seen.found(), vectors);
    }

    private static LogoVector parseLogo(JsonNode answer) {
        float[] vector = vector(answer.path("dims").asInt(), answer.path("vector"));
        return vector == null || !answer.path("model").isTextual() ? LogoVector.without(LookReading.Status.NOT_READY)
                : new LogoVector(LookReading.Status.DONE, answer.path("model").asText(), vector);
    }

    /** The numbers of a vector of the pinned model; null when it is not one of length one. */
    private static float[] vector(int dims, JsonNode numbers) {
        if (dims != DIMENSIONS || !numbers.isArray() || numbers.size() != DIMENSIONS) {
            return null;
        }
        float[] vector = new float[DIMENSIONS];
        double square = 0;
        for (int i = 0; i < DIMENSIONS; i++) {
            if (!numbers.get(i).isNumber()) {
                return null;
            }
            vector[i] = numbers.get(i).floatValue();
            square += (double) vector[i] * vector[i];
        }
        return Math.abs(square - 1) < 0.01 ? vector : null;
    }

    private static LookReading parse(JsonNode answer) {
        JsonNode model = answer.path("model");
        JsonNode objects = answer.path("objects");
        if (!model.isTextual() || !DesignObjects.VERSION.equals(answer.path("list").asText()) || !objects.isArray()
                || objects.isEmpty() || objects.size() > MAX_OBJECTS) {
            return LookReading.without(LookReading.Status.NOT_READY);
        }
        List<LookReading.Found> found = new ArrayList<>(objects.size());
        for (JsonNode object : objects) {
            JsonNode code = object.path("code");
            JsonNode score = object.path("score");
            JsonNode box = object.path("box");
            if (!code.isTextual() || !score.isNumber() || score.asDouble() < 0 || score.asDouble() > 1 || !box.isArray() || box.size() != 4) {
                return LookReading.without(LookReading.Status.NOT_READY);
            }
            found.add(new LookReading.Found(code.asText(), score.asDouble(), box.get(0).asInt(), box.get(1).asInt(), box.get(2).asInt(), box.get(3).asInt()));
        }
        return new LookReading(LookReading.Status.DONE, model.asText(), found);
    }
}
