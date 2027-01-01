package com.thanhdatpb.listingguard.api.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.api.evaluation.listing.BenchmarkCases;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The harness of the live benchmark (AI-LIVE01), offline: a stub on this machine stands in for a vendor. Nothing here needs a
 * key or a network.
 */
class LiveBenchmarkTest {

    private static final String KEY = "test-key-zz-never-in-a-report";
    private static final String ANSWER = "ZZ-STUB-ANSWER";
    private static final String TODAY = "2027-01-15";
    private static final Clock CLOCK = Clock.fixed(Instant.parse(TODAY + "T10:00:00Z"), ZoneOffset.UTC);

    private final AtomicInteger listed = new AtomicInteger();
    private final AtomicInteger asked = new AtomicInteger();
    private volatile int status = 200;
    private HttpServer stub;

    @TempDir
    Path dir;

    @BeforeEach
    void start() throws IOException {
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/v1/models", exchange -> {
            listed.incrementAndGet();
            answer(exchange, 200, "{\"data\":[{\"id\":\"stub-model\"}]}");
        });
        stub.createContext("/v1/chat/completions", exchange -> {
            asked.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            answer(exchange, status, """
                    {"model":"stub-model","choices":[{"finish_reason":"stop","message":{"content":
                    "{\\"verdict\\":\\"unsure\\",\\"reason\\":\\"%s\\"}"}}],
                    "usage":{"prompt_tokens":10,"completion_tokens":5}}""".formatted(ANSWER));
        });
        stub.start();
    }

    @AfterEach
    void stop() {
        stub.stop(0);
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Test
    void withoutAnApprovalNothingIsSent() throws IOException {
        var report = run(configured(null), null, plain(5));

        assertThat(report.path("status").asText()).isEqualTo("BLOCKED");
        assertThat(report.path("refused").toString()).contains("no approval file");
        assertThat(listed.get() + asked.get()).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '\'', textBlock = """
            "freeOnlyConfirmed":true       | "freeOnlyConfirmed":false                   | freeOnlyConfirmed
            "quotaVerifiedOn":"2027-01-15" | "quotaVerifiedOn":"2027-01-07"              | quotaVerifiedOn
            "approvedOn":"2027-01-15"      | "approvedOn":"2027-01-16"                   | approvedOn
            "syntheticInputsOnly":true     | "syntheticInputsOnly":false                 | syntheticInputsOnly
            "maxRequests":20               | "maxRequests":2000                          | maxRequests
            "approvedBy":"the owner"       | "approvedBy":"the owner","key":"pasted-key" | not the expected JSON
            """)
    void anIncompleteApprovalSendsNothing(String from, String to, String reason) throws IOException {
        var report = run(configured(null), approval(20, 100_000).replace(from, to), plain(5));

        assertThat(report.path("status").asText()).isEqualTo("BLOCKED");
        assertThat(report.path("refused").toString()).contains(reason).doesNotContain("pasted-key");
        assertThat(listed.get() + asked.get()).isZero();
    }

    @Test
    void aRouteDeclaredAsPaidIsNeverAsked() throws IOException {
        var report = run(configured(LlmRoutePolicy.Pricing.PAID), approval(20, 100_000), plain(5));

        assertThat(report.path("status").asText()).isEqualTo("BLOCKED");
        assertThat(report.path("providers").path(0).path("status").asText()).isEqualTo("BLOCKED");
        assertThat(listed.get() + asked.get()).isZero();
    }

    @Test
    void theRunStopsAtTheRequestBudgetAndTheReportHoldsNumbersOnly() throws IOException {
        var report = run(configured(null), approval(3, 100_000), plain(5));

        JsonNode provider = report.path("providers").path(0);
        assertThat(listed.get()).isEqualTo(1);
        assertThat(asked.get()).as("the model list is one of the three requests").isEqualTo(2);
        assertThat(provider.path("status").asText()).isEqualTo("PARTIAL");
        assertThat(provider.path("reason").asText()).contains("request budget");
        assertThat(provider.path("discovery").asText()).isEqualTo("LISTED");
        assertThat(provider.path("servedModels").toString()).contains("stub-model");
        JsonNode purpose = provider.path("purposes").path("plain");
        assertThat(purpose.path("requests").asInt()).isEqualTo(2);
        assertThat(purpose.path("inputTokens").asInt()).isEqualTo(20);
        assertThat(purpose.path("latencyMs").has("p95")).as("two requests say nothing about a 95th percentile").isFalse();
        assertThat(Files.readString(dir.resolve("report.json")) + Files.readString(dir.resolve("report.md")))
                .doesNotContain(KEY).doesNotContain(ANSWER);
    }

    @Test
    void aRequestThatCouldPassTheTokenBudgetIsNotSent() throws IOException {
        var report = run(configured(null), approval(20, 30), plain(5));

        assertThat(asked.get()).isZero();
        assertThat(report.path("status").asText()).isEqualTo("BLOCKED");
        assertThat(report.path("providers").path(0).path("reason").asText()).contains("token budget");
    }

    @Test
    void aRefusalOfTheVendorEndsTheRunOfThatProvider() throws IOException {
        status = 429;

        var report = run(configured(null), approval(20, 100_000), plain(5));

        assertThat(asked.get()).isEqualTo(1);
        assertThat(report.path("providers").path(0).path("reason").asText()).contains("429");
        assertThat(report.path("providers").path(0).path("purposes").path("plain").path("failures")
                .path(LlmException.Kind.RATE_LIMIT.name()).asInt()).isEqualTo(1);
    }

    @Test
    void everySyntheticCaseRunsThroughItsProductionPath() throws IOException {
        var report = run(configured(null), approval(200, 2_000_000), BenchmarkCases.all());

        JsonNode provider = report.path("providers").path(0);
        assertThat(provider.path("harnessErrors")).isEmpty();
        assertThat(provider.path("status").asText()).isEqualTo("RUN");
        assertThat(provider.path("purposes").fieldNames()).toIterable().containsExactlyInAnyOrder("trademark_context_judge",
                "listing_context", "policy_citation", "rewrite_suggestion");
        assertThat(asked.get()).isEqualTo(provider.path("requests").asInt() - 1);
    }

    private JsonNode run(LlmProperties configured, String approval, List<LiveBenchmark.Case> cases) throws IOException {
        Path file = approval == null ? null : Files.writeString(dir.resolve("approval.json"), approval);
        return LiveBenchmark.run(configured, file, cases, CLOCK, dir);
    }

    /** One provider on this machine, which free-only mode allows without a declared price. */
    private LlmProperties configured(LlmRoutePolicy.Pricing pricing) {
        var provider = new LlmProperties.Provider("stub", "http://127.0.0.1:" + stub.getAddress().getPort() + "/v1", "unused", KEY,
                6000, 1000, false, false, true, true, null, null, pricing, "", "", 0, 0, null, Set.of(), false, true);
        return new LlmProperties(true, List.of(provider), new LlmProperties.Cache(1, Duration.ofSeconds(1)),
                new LlmProperties.Judge(false, 8, 160, 600, Duration.ofSeconds(5), "trademark-judge-2026-11"), true, 180);
    }

    private static String approval(int maxRequests, long maxTokens) {
        return """
                {"approvedBy":"the owner","approvedOn":"%1$s","syntheticInputsOnly":true,"providers":[{"id":"stub",
                "model":"stub-model","freeOnlyConfirmed":true,"quotaVerifiedOn":"%1$s","requestsPerMinute":6000,
                "requestsPerDay":1000,"maxRequests":%2$d,"maxTokens":%3$d}]}
                """.formatted(TODAY, maxRequests, maxTokens);
    }

    /** Cases that ask one short question each. */
    private static List<LiveBenchmark.Case> plain(int count) {
        var request = new LlmRequest("system", "user", "{}", 40, Duration.ofSeconds(5));
        return IntStream.range(0, count).mapToObj(i -> new LiveBenchmark.Case("plain", "case-" + i, model -> {
            model.complete(request);
            return LiveBenchmark.Score.NONE;
        })).toList();
    }
}
