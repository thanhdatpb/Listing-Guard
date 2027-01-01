package com.thanhdatpb.listingguard.api.llm;

import com.thanhdatpb.listingguard.rag.llm.LlmException;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** One bounded POST, including the response body. Never pass transport messages into audit or API errors. */
final class LlmHttp {
    private static final int MAX_HTTP_BYTES = 512 * 1024;
    private static final Duration REFUSED_ACCOUNT_PAUSE = Duration.ofMinutes(10);

    private LlmHttp() { }

    static byte[] post(HttpClient http, URI endpoint, String key, byte[] body, Duration timeout) {
        var request = HttpRequest.newBuilder(endpoint).timeout(timeout)
                .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        var exchange = http.sendAsync(request, headers -> headers.statusCode() >= 200 && headers.statusCode() < 300
                ? new BoundedBody() : HttpResponse.BodySubscribers.replacing(new byte[0]));
        try {
            var response = exchange.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            int status = response.statusCode();
            if (status == 429) {
                throw new LlmException(LlmException.Kind.RATE_LIMIT, "LLM provider rate limited", status,
                        retryAfter(response.headers().firstValue("Retry-After").orElse(null), Instant.now()));
            }
            if (status < 200 || status >= 300) {
                // Credentials, credit or permission: asking again soon gets the same answer.
                throw new LlmException(LlmException.Kind.BAD_STATUS, "LLM provider rejected request", status,
                        status == 401 || status == 402 || status == 403 ? REFUSED_ACCOUNT_PAUSE : null);
            }
            return response.body();
        } catch (TimeoutException e) {
            exchange.cancel(true);
            throw failure(LlmException.Kind.TIMEOUT, "LLM request timed out");
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw failure(LlmException.Kind.TIMEOUT, "LLM request interrupted");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof LlmException known) {
                throw known;
            }
            if (e.getCause() instanceof HttpTimeoutException) {
                throw failure(LlmException.Kind.TIMEOUT, "LLM request timed out");
            }
            throw failure(LlmException.Kind.BAD_STATUS, "LLM response unavailable");
        }
    }

    private static LlmException failure(LlmException.Kind kind, String message) {
        return new LlmException(kind, message);
    }

    /** Seconds or an HTTP date, kept between one second and one day; null when absent or unreadable. */
    static Duration retryAfter(String header, Instant now) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String value = header.strip();
        Duration wait;
        try {
            wait = value.matches("\\d{1,9}") ? Duration.ofSeconds(Long.parseLong(value))
                    : Duration.between(now, ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
        } catch (DateTimeParseException e) {
            return null;
        }
        return wait.compareTo(Duration.ofSeconds(1)) < 0 ? Duration.ofSeconds(1)
                : wait.compareTo(Duration.ofDays(1)) > 0 ? Duration.ofDays(1) : wait;
    }

    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        @Override public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            value.request(1);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > MAX_HTTP_BYTES - bytes.size()) {
                    result.completeExceptionally(failure(LlmException.Kind.TRUNCATED, "LLM response exceeds byte limit"));
                    subscription.cancel();
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }

        @Override public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        @Override public void onComplete() {
            result.complete(bytes.toByteArray());
        }
    }
}
