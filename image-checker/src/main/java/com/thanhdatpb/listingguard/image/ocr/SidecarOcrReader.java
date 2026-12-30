package com.thanhdatpb.listingguard.image.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.image.sidecar.SidecarUnavailableException;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** {@link OcrReader} on {@code POST /internal/ocr} of the AI sidecar. The input limits are the sidecar's, checked here too. */
public final class SidecarOcrReader implements OcrReader {

    static final int MAX_IMAGE_BYTES = UploadedImage.MAX_BYTES;
    static final int MAX_LINES = 500;

    private final SidecarClient client;
    private final Duration timeout;

    public SidecarOcrReader(SidecarClient client, Duration timeout) {
        this.client = client;
        this.timeout = timeout;
    }

    @Override
    public SidecarState state() {
        return client.state("ocr");
    }

    @Override
    public OcrReading read(byte[] image) {
        if (UploadedImage.inspect(image).isEmpty()) {
            return OcrReading.without(OcrReading.Status.REFUSED);
        }
        try {
            return parse(client.postImage("/internal/ocr", image, timeout));
        } catch (SidecarUnavailableException e) {
            return OcrReading.without(e.reason() == SidecarUnavailableException.Reason.REFUSED
                    ? OcrReading.Status.REFUSED : OcrReading.Status.NOT_READY);
        }
    }

    private static OcrReading parse(JsonNode answer) {
        JsonNode model = answer.path("model");
        JsonNode found = answer.path("lines");
        if (!model.isTextual() || model.asText().isBlank() || !found.isArray() || found.size() > MAX_LINES || !answer.path("truncated").isBoolean()) {
            return OcrReading.without(OcrReading.Status.NOT_READY);
        }
        List<OcrReading.Line> lines = new ArrayList<>(found.size());
        boolean cut = answer.path("truncated").asBoolean();
        for (JsonNode line : found) {
            JsonNode text = line.path("text");
            JsonNode confidence = line.path("confidence");
            JsonNode box = line.path("box");
            if (!text.isTextual() || text.asText().isBlank() || !confidence.isNumber() || !validBox(box)) {
                cut = true;
                continue;
            }
            double score = confidence.asDouble();
            if (!(score >= 0 && score <= 1)) {
                cut = true;
                continue;
            }
            lines.add(new OcrReading.Line(text.asText(), score,
                    box.get(0).asInt(), box.get(1).asInt(), box.get(2).asInt(), box.get(3).asInt()));
        }
        if (lines.isEmpty() && !found.isEmpty()) {
            return OcrReading.without(OcrReading.Status.NOT_READY);
        }
        return new OcrReading(lines.isEmpty() ? OcrReading.Status.EMPTY : OcrReading.Status.DONE, model.asText(), lines, cut);
    }

    private static boolean validBox(JsonNode box) {
        if (!box.isArray() || box.size() != 4) {
            return false;
        }
        for (JsonNode coordinate : box) {
            if (!coordinate.isIntegralNumber() || !coordinate.canConvertToInt() || coordinate.asInt() < 0) {
                return false;
            }
        }
        return box.get(0).asInt() < box.get(2).asInt() && box.get(1).asInt() < box.get(3).asInt();
    }
}
