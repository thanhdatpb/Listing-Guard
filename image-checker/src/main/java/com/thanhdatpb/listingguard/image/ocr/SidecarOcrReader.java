package com.thanhdatpb.listingguard.image.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.image.sidecar.SidecarUnavailableException;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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
        String boundary = "lg" + UUID.randomUUID().toString().replace("-", "");
        try {
            return parse(client.post("/internal/ocr", "multipart/form-data; boundary=" + boundary,
                    multipart(boundary, image), timeout));
        } catch (SidecarUnavailableException e) {
            return OcrReading.without(e.reason() == SidecarUnavailableException.Reason.REFUSED
                    ? OcrReading.Status.REFUSED : OcrReading.Status.NOT_READY);
        }
    }

    /** One part named {@code image}; the seller's file name is never sent. */
    private static byte[] multipart(String boundary, byte[] image) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(image.length + 256);
        body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"image\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(image);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return body.toByteArray();
    }

    private static OcrReading parse(JsonNode answer) {
        JsonNode model = answer.path("model");
        JsonNode found = answer.path("lines");
        if (!model.isTextual() || !found.isArray() || found.size() > MAX_LINES || !answer.path("truncated").isBoolean()) {
            return OcrReading.without(OcrReading.Status.NOT_READY);
        }
        List<OcrReading.Line> lines = new ArrayList<>(found.size());
        for (JsonNode line : found) {
            JsonNode text = line.path("text");
            JsonNode confidence = line.path("confidence");
            JsonNode box = line.path("box");
            if (!text.isTextual() || !confidence.isNumber() || !box.isArray() || box.size() != 4) {
                return OcrReading.without(OcrReading.Status.NOT_READY);
            }
            lines.add(new OcrReading.Line(text.asText(), confidence.asDouble(),
                    box.get(0).asInt(), box.get(1).asInt(), box.get(2).asInt(), box.get(3).asInt()));
        }
        return new OcrReading(lines.isEmpty() ? OcrReading.Status.EMPTY : OcrReading.Status.DONE, model.asText(), lines,
                answer.path("truncated").asBoolean());
    }
}
