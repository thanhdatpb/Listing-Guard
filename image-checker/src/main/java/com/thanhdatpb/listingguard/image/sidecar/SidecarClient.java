package com.thanhdatpb.listingguard.image.sidecar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.image.sidecar.SidecarUnavailableException.Reason;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The HTTP side of the AI sidecar (ADR-081), on the JDK client. Every call has a deadline for the whole exchange and
 * is made once: nothing is retried while a person waits. Nothing that is sent or received is logged.
 *
 * <p>The sidecar is on the internal network only, so no proxy and no redirect is followed.
 */
public final class SidecarClient implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SidecarClient.class);

    private final ObjectMapper json = new ObjectMapper();
    private final URI base;
    private final Duration healthTimeout;
    private final HttpClient http;

    public SidecarClient(String baseUrl, Duration connectTimeout) {
        this.base = parseBaseUrl(baseUrl);
        this.healthTimeout = positive(connectTimeout);
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .proxy(HttpClient.Builder.NO_PROXY)
                .build();
    }

    /** @throws IllegalArgumentException when the value is not a plain {@code http(s)://host[:port][/path]} address */
    static URI parseBaseUrl(String value) {
        String text = value == null ? "" : value.strip();
        while (text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        URI uri;
        try {
            uri = URI.create(text);
        } catch (IllegalArgumentException e) {
            uri = null;
        }
        boolean plain = uri != null && uri.getHost() != null && uri.getUserInfo() == null && uri.getQuery() == null
                && uri.getFragment() == null && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()));
        if (!plain) {
            // the value is not repeated: it could hold a password
            throw new IllegalArgumentException("listing-guard.ai.sidecar.base-url must be an address such as http://ai-sidecar:8000");
        }
        return uri;
    }

    private static Duration positive(Duration timeout) {
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("A timeout of the AI sidecar must be longer than zero");
        }
        return timeout;
    }

    /** Whether the part {@code "ocr"}, {@code "embed"} or {@code "look"} says it is ready, or that the sidecar does not load it. Never throws. */
    public SidecarState state(String part) {
        try {
            JsonNode health = send(HttpRequest.newBuilder(resolve("/health")).GET(), healthTimeout).path(part);
            return health.path("off").asBoolean(false) ? SidecarState.OFF : health.path("ready").asBoolean(false) ? SidecarState.READY : SidecarState.NOT_READY;
        } catch (SidecarUnavailableException e) {
            return SidecarState.NOT_READY;
        }
    }

    /** @throws SidecarUnavailableException for anything but a JSON object answered with HTTP 200 in time */
    public JsonNode post(String path, String contentType, byte[] body, Duration timeout) {
        return send(HttpRequest.newBuilder(resolve(path))
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)), positive(timeout));
    }

    /**
     * {@link #post} of one picture as a multipart body with one part named {@code image}; the name of the person's file is never sent.
     *
     * @throws SidecarUnavailableException as {@link #post}
     */
    public JsonNode postImage(String path, byte[] image, Duration timeout) {
        String boundary = "lg" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream(image.length + 256);
        body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"image\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(image);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return post(path, "multipart/form-data; boundary=" + boundary, body.toByteArray(), timeout);
    }

    private URI resolve(String path) {
        return URI.create(base + path);
    }

    private JsonNode send(HttpRequest.Builder request, Duration timeout) {
        HttpRequest built = request.timeout(timeout).build();
        String path = built.uri().getPath();
        CompletableFuture<HttpResponse<byte[]>> call = http.sendAsync(built, HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            // the request's own timeout ends with the headers; this one also covers a body that stops halfway
            response = call.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            call.cancel(true);
            throw unavailable(path, Reason.TIMEOUT);
        } catch (InterruptedException e) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            throw unavailable(path, Reason.TIMEOUT);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            boolean late = cause instanceof HttpTimeoutException && !(cause instanceof HttpConnectTimeoutException);
            throw unavailable(path, late ? Reason.TIMEOUT : Reason.UNREACHABLE);
        }
        int status = response.statusCode();
        if (status != 200) {
            throw unavailable(path, switch (status) {
                case 503 -> Reason.BUSY;
                case 400, 413, 415, 422 -> Reason.REFUSED;
                default -> Reason.BAD_ANSWER;
            });
        }
        try {
            JsonNode answer = json.readTree(response.body());
            if (answer == null || !answer.isObject()) {
                throw unavailable(path, Reason.BAD_ANSWER);
            }
            return answer;
        } catch (IOException e) {
            // no message of the parser: it quotes a piece of the body
            throw unavailable(path, Reason.BAD_ANSWER);
        }
    }

    private static SidecarUnavailableException unavailable(String path, Reason reason) {
        log.warn("AI sidecar {}: {}", path, reason);
        return new SidecarUnavailableException(reason);
    }

    @Override
    public void close() {
        http.shutdownNow();
    }
}
