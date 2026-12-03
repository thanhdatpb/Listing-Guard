package com.thanhdatpb.listingguard.api.workspace.duplicates;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A sidecar that embeds without a model. A text that holds {@code angle=<degrees>} (the last one counts) gets the unit vector at that angle in the plane of the first two dimensions, so
 * two such texts have the cosine similarity {@code cos(difference)} exactly: 10 degrees 0.985, 30 degrees 0.866, 40 degrees 0.766, 45 degrees 0.707. A text without
 * the tag gets a unit vector on a dimension of its own, whose similarity to anything else is about 0. All texts are invented.
 */
final class FakeSidecar {

    private static final Pattern ANGLE = Pattern.compile("angle=(\\d+)");

    final AtomicInteger calls = new AtomicInteger();
    final AtomicInteger texts = new AtomicInteger();
    volatile boolean failing;
    /** The model the sidecar says it used; the real one is read from the provider bean once the context is up. */
    final AtomicReference<String> model = new AtomicReference<>("not-set");
    private final ObjectMapper json = new ObjectMapper();
    private final HttpServer server;

    FakeSidecar() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/internal/embed", exchange -> {
            calls.incrementAndGet();
            if (failing) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            JsonNode body = json.readTree(exchange.getRequestBody());
            StringBuilder vectors = new StringBuilder();
            for (JsonNode text : body.path("texts")) {
                texts.incrementAndGet();
                vectors.append(vectors.length() == 0 ? "" : ",").append(vector(text.asText()));
            }
            byte[] answer = ("{\"model\":\"" + model.get() + "\",\"dims\":384,\"vectors\":[" + vectors + "]}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, answer.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(answer);
            }
        });
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    static float[] vectorOf(String text) {
        float[] vector = new float[384];
        Matcher angle = ANGLE.matcher(text);
        String last = null;
        while (angle.find()) {
            last = angle.group(1);
        }
        if (last != null) {
            double radians = Math.toRadians(Integer.parseInt(last));
            vector[0] = (float) Math.cos(radians);
            vector[1] = (float) Math.sin(radians);
        } else {
            vector[2 + Math.floorMod(text.hashCode(), 380)] = 1f;
        }
        return vector;
    }

    private static String vector(String text) {
        float[] values = vectorOf(text);
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            out.append(i == 0 ? "" : ",").append(values[i]);
        }
        return out.append(']').toString();
    }

    void stop() {
        server.stop(0);
    }
}
