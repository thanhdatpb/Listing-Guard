package com.thanhdatpb.listingguard.image.look;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.image.sidecar.SidecarUnavailableException;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * {@link PictureLooker} on {@code POST /internal/look} of the AI sidecar. An answer of another list, or one that is not well formed, is no answer
 * ({@code NOT_READY}): a picture is never taken as looked at on it.
 */
public final class SidecarPictureLooker implements PictureLooker {

    private static final int MAX_OBJECTS = 100;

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
        if (UploadedImage.inspect(image).isEmpty()) {
            return LookReading.without(LookReading.Status.REFUSED);
        }
        try {
            return parse(client.postImage("/internal/look", image, timeout));
        } catch (SidecarUnavailableException e) {
            return LookReading.without(e.reason() == SidecarUnavailableException.Reason.REFUSED
                    ? LookReading.Status.REFUSED : LookReading.Status.NOT_READY);
        }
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
