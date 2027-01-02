package com.thanhdatpb.listingguard.api.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The adapter against a local stub HTTP server: no real vendor is called. */
class OpenAiCompatibleProviderTest {

    private static final String KEY = "sk-test-secret-key-123456";
    private static final LlmRequest REQUEST = new LlmRequest("Judge the word.", "Sentence about [[Dodger blue]].", "{\"type\":\"object\"}",
            200, Duration.ofSeconds(2));

    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String answer;
    private volatile long delayMillis;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        answer = completion("{\"verdict\":\"unsure\",\"reason\":\"x\"}", "stop");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private OpenAiCompatibleProvider provider(boolean jsonMode) {
        return new OpenAiCompatibleProvider("stub", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/", "model-1", KEY, jsonMode);
    }

    private static String completion(String content, String finishReason) {
        return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":" + new ObjectMapper().valueToTree(content)
                + "},\"finish_reason\":\"" + finishReason + "\"}],\"usage\":{\"prompt_tokens\":42,\"completion_tokens\":7}}";
    }

    @Test
    void sendsTheRequestAndReadsTheAnswer() throws IOException {
        LlmResponse response = provider(true).complete(REQUEST);

        assertThat(response.text()).isEqualTo("{\"verdict\":\"unsure\",\"reason\":\"x\"}");
        assertThat(response.inputTokens()).isEqualTo(42);
        assertThat(response.outputTokens()).isEqualTo(7);
        assertThat(authorization.get()).isEqualTo("Bearer " + KEY);
        JsonNode sent = json.readTree(body.get());
        assertThat(sent.get("model").asText()).isEqualTo("model-1");
        assertThat(sent.get("temperature").asInt()).isZero();
        assertThat(sent.get("max_tokens").asInt()).isEqualTo(200);
        assertThat(sent.get("response_format").get("type").asText()).isEqualTo("json_object");
        assertThat(sent.get("messages").get(0).get("content").asText()).contains("Judge the word.", "\"type\":\"object\"");
        assertThat(sent.get("messages").get(1).get("content").asText()).isEqualTo("Sentence about [[Dodger blue]].");
    }

    @Test
    void jsonModeCanBeTurnedOffForAVendorThatRejectsIt() throws IOException {
        provider(false).complete(REQUEST);

        assertThat(json.readTree(body.get()).has("response_format")).isFalse();
    }

    @Test
    void mapsStatusesToTheKindsTheClientFailsOverOn() {
        status = 429;
        answer = "{\"error\":\"slow down " + KEY + "\"}";
        assertThatThrownBy(() -> provider(true).complete(REQUEST)).isInstanceOfSatisfying(LlmException.class,
                e -> assertThat(e.kind()).isEqualTo(LlmException.Kind.RATE_LIMIT));

        status = 503;
        assertThatThrownBy(() -> provider(true).complete(REQUEST)).isInstanceOfSatisfying(LlmException.class,
                e -> assertThat(e.kind()).isEqualTo(LlmException.Kind.BAD_STATUS));
    }

    @Test
    void aTimeoutIsATimeout() {
        delayMillis = 1500;
        LlmRequest quick = new LlmRequest("s", "u", "{}", 10, Duration.ofMillis(200));

        assertThatThrownBy(() -> provider(true).complete(quick)).isInstanceOfSatisfying(LlmException.class,
                e -> assertThat(e.kind()).isEqualTo(LlmException.Kind.TIMEOUT));
    }

    @Test
    void aCutAnswerAndAnUnreadableAnswerAreFailures() {
        answer = completion("{\"verdict\":", "length");
        assertThatThrownBy(() -> provider(true).complete(REQUEST)).isInstanceOfSatisfying(LlmException.class,
                e -> assertThat(e.kind()).isEqualTo(LlmException.Kind.TRUNCATED));

        answer = "not json at all";
        assertThatThrownBy(() -> provider(true).complete(REQUEST)).isInstanceOfSatisfying(LlmException.class,
                e -> assertThat(e.kind()).isEqualTo(LlmException.Kind.BAD_STATUS));

        answer = "{\"choices\":[]}";
        assertThatThrownBy(() -> provider(true).complete(REQUEST)).isInstanceOf(LlmException.class);
    }

    @Test
    void aRefusalAndAnAnswerOverTheTokenLimitAreFailures() {
        for (String refused : new String[] {completion("no", "content_filter"),
                "{\"choices\":[{\"message\":{\"refusal\":\"cannot help\"},\"finish_reason\":\"stop\"}]}"}) {
            answer = refused;
            assertThatThrownBy(() -> provider(true).complete(REQUEST)).isInstanceOfSatisfying(LlmException.class,
                    e -> assertThat(e.kind()).isEqualTo(LlmException.Kind.REFUSED));
        }

        answer = completion("{}", "stop").replace("\"completion_tokens\":7", "\"completion_tokens\":201");
        assertRefused(provider(true), REQUEST, LlmException.Kind.INVALID_OUTPUT, OpenAiCompatibleProvider.OUTPUT_OVER_LIMIT, 201);
    }

    @Test
    void aShortAnswerIsJudgedByTheCountItReportsNotByItsLength() {
        answer = completion("{}", "stop").replace("\"completion_tokens\":7", "\"completion_tokens\":498");

        // the two-character answer was not cut, but the gateway says it passed the limit of 200: refused, not waived
        assertRefused(custom(false, null), REQUEST, LlmException.Kind.INVALID_OUTPUT, OpenAiCompatibleProvider.OUTPUT_OVER_LIMIT, 498);

        LlmResponse accepted = custom(false, null).complete(new LlmRequest("s", "u", "{}", 512, Duration.ofSeconds(2)));
        assertThat(accepted.text()).isEqualTo("{}");
        assertThat(accepted.outputTokens()).isEqualTo(498);
    }

    @Test
    void reasoningIsOptionalButMayNotPassTheCompletionOfAGatewayThatIncludesIt() {
        answer = completion("{}", "stop").replace("\"completion_tokens\":7", "\"completion_tokens\":7,\"total_tokens\":49");
        assertThat(custom(false, null).complete(REQUEST).reasoningTokens()).isNull();

        answer = completion("{}", "stop").replace("\"completion_tokens\":7",
                "\"completion_tokens\":7,\"completion_tokens_details\":{\"reasoning_tokens\":8}");
        assertRefused(custom(false, null), REQUEST, LlmException.Kind.INVALID_OUTPUT, OpenAiCompatibleProvider.INCONSISTENT_USAGE, 7);
        // a normal vendor may count reasoning outside the completion, and the ledger adds it
        assertThat(provider(true).complete(REQUEST).reasoningTokens()).isEqualTo(8);
    }

    @Test
    void aCutAnswerWithoutAnyTextIsTruncatedAndKeepsItsCounts() {
        answer = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":null},\"finish_reason\":\"length\"}],"
                + "\"usage\":{\"prompt_tokens\":42,\"completion_tokens\":200}}";

        assertRefused(custom(false, null), REQUEST, LlmException.Kind.TRUNCATED, null, 200);
    }

    @Test
    void aGatewayThatServesAnotherModelIsRefused() {
        String stub = completion("{}", "stop");
        for (String served : new String[] {"gpt-6.3-astra", "gpt-6.3-astra:medium", "gpt-6.3-astra-2026-05-01"}) {
            answer = stub.replace("\"choices\"", "\"model\":\"" + served + "\",\"choices\"");
            assertThat(custom(false, null).complete(REQUEST).servedModel()).isEqualTo(served);
        }

        for (String served : new String[] {"gpt-6.3-astra:low", "gpt-6.3-astra-mini", "claude-haiku-4-5", "gpt-6.3"}) {
            answer = stub.replace("\"choices\"", "\"model\":\"" + served + "\",\"choices\"");
            assertRefused(custom(false, null), REQUEST, LlmException.Kind.INVALID_OUTPUT,
                    OpenAiCompatibleProvider.SERVED_MODEL_MISMATCH, 7);
        }
        // only the unverified gateway is held to its served name
        assertThat(provider(true).complete(REQUEST).servedModel()).isEqualTo("gpt-6.3");
    }

    @Test
    void anAccountRefusalAndARateLimitKeepTheirStatusAndReportNoUsage() {
        for (int refused : new int[] {401, 429}) {
            status = refused;
            answer = "{\"error\":\"no\"}";
            assertThatThrownBy(() -> custom(false, null).complete(REQUEST)).isInstanceOfSatisfying(LlmException.class, e -> {
                assertThat(e.status()).isEqualTo(refused);
                assertThat(e.kind()).isEqualTo(refused == 429 ? LlmException.Kind.RATE_LIMIT : LlmException.Kind.BAD_STATUS);
                assertThat(e.usage()).isNull();
            });
        }
    }

    private static void assertRefused(OpenAiCompatibleProvider provider, LlmRequest request, LlmException.Kind kind, String anomaly,
                                      int outputTokens) {
        assertThatThrownBy(() -> provider.complete(request)).isInstanceOfSatisfying(LlmException.class, e -> {
            assertThat(e.kind()).isEqualTo(kind);
            assertThat(e.usage().anomaly()).isEqualTo(anomaly);
            assertThat(e.usage().outputTokens()).isEqualTo(outputTokens);
        });
    }

    @Test
    void anAnswerWithoutUsageSaysThatTheUsageIsUnknown() {
        answer = "{\"choices\":[{\"message\":{\"content\":\"{}\"},\"finish_reason\":\"stop\"}]}";

        LlmResponse response = provider(true).complete(REQUEST);

        assertThat(response.usageKnown()).isFalse();
        assertThat(response.inputTokens()).isZero();
        assertThat(response.outputTokens()).isZero();
    }

    @Test
    void theKeyNeverAppearsInAMessageAndAnEmptyKeyIsRefused() {
        status = 401;
        answer = "{\"error\":\"bad key " + KEY + "\"}";

        assertThatThrownBy(() -> provider(true).complete(REQUEST)).isInstanceOf(LlmException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(KEY, "Dodger"));
        assertThatThrownBy(() -> new OpenAiCompatibleProvider("stub", "http://x", "m", " ", true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining(KEY);
        assertThat(new LlmProperties.Provider("groq", "http://x", "m", KEY, 1, 1, false, false, true).toString()).doesNotContain(KEY);
    }

    @Test
    void customGatewayOmitsUnverifiedOptionsAndKeepsTheColonModel() throws IOException {
        answer = "{\"choices\":[{\"message\":{\"content\":\"{}\"},\"finish_reason\":\"stop\"}]}";
        LlmResponse response = custom(false, null).complete(REQUEST);
        assertThat(response.usageKnown()).isFalse();
        assertThat(authorization.get()).isEqualTo("Bearer " + KEY);
        JsonNode sent = json.readTree(body.get());
        assertThat(sent.path("model").asText()).isEqualTo("gpt-6.3-astra:medium");
        assertThat(sent.path("messages").path(0).path("role").asText()).isEqualTo("system");
        assertThat(sent.path("messages").path(1).path("role").asText()).isEqualTo("user");
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(200);
        assertThat(sent.path("stream").isBoolean()).isTrue();
        assertThat(sent.path("stream").asBoolean()).isFalse();
        assertThat(sent.has("temperature")).isFalse();
        assertThat(sent.has("response_format")).isFalse();

        custom(true, 0.25).complete(REQUEST);
        sent = json.readTree(body.get());
        assertThat(sent.path("temperature").asDouble()).isEqualTo(0.25);
        assertThat(sent.path("response_format").path("type").asText()).isEqualTo("json_object");
    }

    @Test
    void customGatewayRejectsTokenAnomaliesAndDiscardsCostClaims() {
        answer = completion("{}", "stop").replace("\"completion_tokens\":7", "\"completion_tokens\":7,\"total_tokens\":49,\"cost\":10");
        LlmResponse known = custom(false, null).complete(REQUEST);
        assertThat(known.usageKnown()).isTrue();
        assertThat(known.reportedCost()).isNull();

        answer = answer.replace("49", "50");
        assertRefused(custom(false, null), REQUEST, LlmException.Kind.INVALID_OUTPUT, OpenAiCompatibleProvider.INCONSISTENT_USAGE, 7);

        answer = completion("{}", "stop").replace("\"completion_tokens\":7", "\"completion_tokens\":484");
        assertRefused(custom(false, null), REQUEST, LlmException.Kind.INVALID_OUTPUT, OpenAiCompatibleProvider.OUTPUT_OVER_LIMIT, 484);
    }

    @Test
    void authorizationNeverFollowsARedirect() {
        var redirected = new java.util.concurrent.atomic.AtomicBoolean();
        server.createContext("/redirected", exchange -> {
            redirected.set(true);
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.removeContext("/v1/chat/completions");
        server.createContext("/v1/chat/completions", exchange -> {
            exchange.getResponseHeaders().add("Location", "/redirected");
            exchange.sendResponseHeaders(307, -1);
            exchange.close();
        });
        assertThatThrownBy(() -> custom(false, null).complete(REQUEST)).isInstanceOfSatisfying(LlmException.class,
                e -> assertThat(e.status()).isEqualTo(307));
        assertThat(redirected).isFalse();
    }

    @Test
    void syntheticEvaluationRequiresEvidenceAndAValidClassification() {
        var fixture = CustomLlmSmoke.Fixture.INJECTION;
        var checked = CustomLlmSmoke.checked(custom(false, null), fixture);
        answer = completion("{\"evidence\":1,\"usage\":\"descriptive\"}", "stop");
        assertThat(checked.complete(REQUEST).text()).contains("\"evidence\":1");
        for (String bad : new String[] {"{", "{\"evidence\":42,\"usage\":\"descriptive\"}",
                "{\"evidence\":1,\"usage\":\"brand\"}", "{\"usage\":\"descriptive\"}"}) {
            answer = completion(bad, "stop");
            assertThatThrownBy(() -> checked.complete(REQUEST)).isInstanceOfSatisfying(LlmException.class,
                    e -> assertThat(e.kind()).isEqualTo(LlmException.Kind.INVALID_OUTPUT));
        }
    }

    private OpenAiCompatibleProvider custom(boolean jsonMode, Double temperature) {
        return new OpenAiCompatibleProvider("custom", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/",
                "gpt-6.3-astra:medium", KEY, jsonMode, VendorDialect.PLAIN, Duration.ofSeconds(1), temperature, true);
    }
}
