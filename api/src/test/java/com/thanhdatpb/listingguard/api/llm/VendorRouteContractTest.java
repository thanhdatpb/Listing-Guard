package com.thanhdatpb.listingguard.api.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.api.llm.LlmRoutePolicy.Vendor;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What each vendor is sent and which of its answers are refused (ADR-146), against a local stub: no real vendor is called. */
class VendorRouteContractTest {

    private static final String KEY = "sk-test-secret-key-123456";
    private static final String FREE = "vendor/model:free";
    private static final LlmRequest REQUEST = new LlmRequest("Explain the finding.", "Made-up context.", "{\"type\":\"object\"}", 200,
            Duration.ofSeconds(2));

    private final ObjectMapper json = new ObjectMapper();
    private final AtomicReference<String> body = new AtomicReference<>();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String answer;
    private volatile String retryAfter;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (retryAfter != null) {
                exchange.getResponseHeaders().add("Retry-After", retryAfter);
            }
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        answer = answer(FREE, "0");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    private OpenAiCompatibleProvider provider(String model, VendorDialect dialect) {
        return new OpenAiCompatibleProvider("stub", baseUrl(), model, KEY, false, dialect);
    }

    private OpenAiCompatibleProvider openRouter(String model, boolean freeOnly) {
        return provider(model, new VendorDialect(Vendor.OPENROUTER, freeOnly, true, true));
    }

    private static String answer(String model, String cost) {
        return "{\"model\":\"" + model + "\",\"choices\":[{\"message\":{\"content\":\"{}\"},\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":42,\"completion_tokens\":7,\"completion_tokens_details\":{\"reasoning_tokens\":3}"
                + (cost == null ? "" : ",\"cost\":" + cost) + "}}";
    }

    private static LlmException refused(Runnable call) {
        return catchThrowableOfType(LlmException.class, call::run);
    }

    @Test
    void openRouterGetsNoFallbackNoCollectionNoPluginAndAPriceCeilingOfZero() throws IOException {
        openRouter(FREE, true).complete(REQUEST);

        JsonNode sent = json.readTree(body.get());
        assertThat(sent.get("provider")).isEqualTo(json.readTree("""
                {"allow_fallbacks":false,"require_parameters":true,"data_collection":"deny","zdr":true,
                 "max_price":{"prompt":0,"completion":0,"request":0,"image":0}}"""));
        assertThat(sent.get("plugins")).isEqualTo(json.readTree("[{\"id\":\"web\",\"enabled\":false}]"));
        assertThat(sent.get("reasoning")).isEqualTo(json.readTree("{\"enabled\":false}"));
        assertThat(sent.has("response_format")).isFalse();
        assertThat(sent.has("chat_template_kwargs")).isFalse();
    }

    @Test
    void outsideFreeOnlyOpenRouterHasNoPriceCeilingAndTheReportedCostIsKept() throws IOException {
        answer = answer("vendor/model", "0.000123");

        LlmResponse response = provider("vendor/model", new VendorDialect(Vendor.OPENROUTER, false, false, false)).complete(REQUEST);

        JsonNode sent = json.readTree(body.get());
        assertThat(sent.get("provider")).isEqualTo(
                json.readTree("{\"allow_fallbacks\":false,\"require_parameters\":true,\"data_collection\":\"deny\"}"));
        assertThat(sent.has("reasoning")).isFalse();
        assertThat(response.reportedCost()).isEqualByComparingTo("0.000123");
        assertThat(response.reasoningTokens()).isEqualTo(3);
    }

    @Test
    void nvidiaGetsTheReasoningSwitchAndNothingElse() throws IOException {
        answer = answer("nvidia/model", null);

        provider("nvidia/model", new VendorDialect(Vendor.NVIDIA, true, true, true)).complete(REQUEST);

        JsonNode sent = json.readTree(body.get());
        assertThat(sent.get("chat_template_kwargs")).isEqualTo(json.readTree("{\"enable_thinking\":false}"));
        assertThat(sent.fieldNames()).toIterable().containsExactlyInAnyOrder("model", "temperature", "max_tokens", "messages",
                "chat_template_kwargs");
    }

    @Test
    void anyOtherVendorIsSentAndAnsweredAsBefore() throws IOException {
        answer = answer("whatever-it-says", "5");

        assertThat(provider(FREE, VendorDialect.PLAIN).complete(REQUEST).text()).isEqualTo("{}");
        assertThat(json.readTree(body.get()).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("model", "temperature", "max_tokens", "messages");
    }

    @Test
    void theFreeVariantMayAnswerByItsDatedName() {
        for (String served : new String[] {FREE, "vendor/model-20261101:free", "vendor/model", "vendor/model-20261101"}) {
            answer = answer(served, "0");
            assertThat(openRouter(FREE, true).complete(REQUEST).text()).as(served).isEqualTo("{}");
        }
    }

    @Test
    void anotherModelIsRefused() {
        String[][] cases = {
                {FREE, "vendor/other:free", "0"},
                {FREE, "vendor/model-mini:free", "0"},
                {FREE, "vendor/model", null},
                {FREE, "vendor/model-20261101", null},
                {"vendor/model", "vendor/model-20261101", "0"},
                {FREE, "", "0"}};
        for (String[] c : cases) {
            answer = answer(c[1], c[2]);
            LlmException e = refused(() -> openRouter(c[0], true).complete(REQUEST));
            assertThat(e).as(c[0] + " answered as " + c[1]).isNotNull();
            assertThat(e.kind()).isEqualTo(LlmException.Kind.BAD_STATUS);
            assertThat(e.retryAfter()).isEqualTo(Duration.ofMinutes(10));
            assertThat(e.accountWide()).isFalse();
            assertThat(e.getMessage()).doesNotContain("vendor/");
        }
        answer = "{\"choices\":[{\"message\":{\"content\":\"{}\"},\"finish_reason\":\"stop\"}]}";
        assertThat(refused(() -> provider("nvidia/model", new VendorDialect(Vendor.NVIDIA, true, true, true)).complete(REQUEST)))
                .isNotNull();
    }

    @Test
    void aChargeOnAFreeOnlyCallStopsTheAccountForADay() {
        answer = answer(FREE, "0.0001");

        LlmException e = refused(() -> openRouter(FREE, true).complete(REQUEST));

        assertThat(e.status()).isEqualTo(402);
        assertThat(e.retryAfter()).isEqualTo(Duration.ofHours(24));
        assertThat(e.accountWide()).isTrue();
    }

    @Test
    void aRateLimitSaysHowLongToWaitAndARefusedAccountWaitsTenMinutes() {
        status = 429;
        retryAfter = "30";
        LlmException limited = refused(() -> openRouter(FREE, true).complete(REQUEST));
        assertThat(limited.kind()).isEqualTo(LlmException.Kind.RATE_LIMIT);
        assertThat(limited.retryAfter()).isEqualTo(Duration.ofSeconds(30));
        assertThat(limited.accountWide()).isTrue();

        retryAfter = null;
        assertThat(refused(() -> openRouter(FREE, true).complete(REQUEST)).retryAfter()).isNull();

        for (int refusedStatus : new int[] {401, 402, 403}) {
            status = refusedStatus;
            answer = "{\"error\":\"" + KEY + "\"}";
            LlmException e = refused(() -> openRouter(FREE, true).complete(REQUEST));
            assertThat(e.status()).isEqualTo(refusedStatus);
            assertThat(e.retryAfter()).isEqualTo(Duration.ofMinutes(10));
            assertThat(e).hasMessageNotContaining(KEY);
        }

        status = 503;
        LlmException down = refused(() -> openRouter(FREE, true).complete(REQUEST));
        assertThat(down.status()).isEqualTo(503);
        assertThat(down.retryAfter()).isNull();
        assertThat(down.accountWide()).isFalse();
    }

    @Test
    void retryAfterIsSecondsOrADateBetweenOneSecondAndOneDay() {
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        String inTwoMinutes = DateTimeFormatter.RFC_1123_DATE_TIME.format(now.plusSeconds(120).atZone(ZoneOffset.UTC));

        assertThat(LlmHttp.retryAfter(" 30 ", now)).isEqualTo(Duration.ofSeconds(30));
        assertThat(LlmHttp.retryAfter(inTwoMinutes, now)).isEqualTo(Duration.ofMinutes(2));
        assertThat(LlmHttp.retryAfter("0", now)).isEqualTo(Duration.ofSeconds(1));
        assertThat(LlmHttp.retryAfter("999999999", now)).isEqualTo(Duration.ofDays(1));
        assertThat(LlmHttp.retryAfter("Wed, 1 Jan 2020 00:00:00 GMT", now)).isEqualTo(Duration.ofSeconds(1));
        for (String unreadable : new String[] {null, "", "soon", "-5", "1.5", "99999999999999999999"}) {
            assertThat(LlmHttp.retryAfter(unreadable, now)).as(unreadable).isNull();
        }
    }

    @Test
    void theAnalyzerAdapterAsksAndChecksTheSameWay() throws IOException {
        var analyzer = new ApiLlmProvider(baseUrl(), FREE, KEY, false, new VendorDialect(Vendor.OPENROUTER, true, true, true));

        assertThat(analyzer.complete(REQUEST).text()).isEqualTo("{}");
        assertThat(json.readTree(body.get()).path("provider").path("max_price").path("prompt").asInt()).isZero();

        answer = answer("vendor/other:free", "0");
        assertThat(refused(() -> analyzer.complete(REQUEST))).isNotNull();
    }
}
