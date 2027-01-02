package com.thanhdatpb.listingguard.api.llm;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmException.Kind;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

/** ADR-011 PR 3. The transport validates the completion; policy findings and citations are verified separately. */
public final class ApiLlmProvider implements LlmProvider {
    private static final Duration MAX_TIMEOUT = Duration.ofSeconds(30);
    private static final int MAX_TOKENS = 1_500;
    private static final int MAX_TEXT_CHARS = 65_536;
    private static final int MAX_USAGE_TOKENS = 10_000_000;
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    private final ObjectMapper json = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private final HttpClient http;
    private final URI endpoint;
    private final String model;
    private final String key;
    private final boolean jsonMode;
    private final VendorDialect dialect;

    public ApiLlmProvider(String baseUrl, String model, String key, boolean jsonMode) {
        this(baseUrl, model, key, jsonMode, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    ApiLlmProvider(String baseUrl, String model, String key, boolean jsonMode, HttpClient http) {
        this(baseUrl, model, key, jsonMode, http, VendorDialect.PLAIN);
    }

    ApiLlmProvider(String baseUrl, String model, String key, boolean jsonMode, VendorDialect dialect) {
        this(baseUrl, model, key, jsonMode, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build(), dialect);
    }

    private ApiLlmProvider(String baseUrl, String model, String key, boolean jsonMode, HttpClient http, VendorDialect dialect) {
        this.dialect = dialect;
        if (key == null || key.isBlank() || !key.strip().matches("[!-~]+")) {
            throw new IllegalArgumentException("Set a valid LISTING_GUARD_ANALYZER_LLM_API_KEY when the policy analyzer is enabled");
        }
        if (model == null || !model.matches("[a-zA-Z0-9._:/-]{1,200}")) {
            throw new IllegalArgumentException("Set a versioned listing-guard.analyzer.llm.model");
        }
        this.endpoint = endpoint(baseUrl);
        this.model = model;
        this.key = key.strip();
        this.jsonMode = jsonMode;
        this.http = http;
    }

    @Override
    public String modelId() {
        return "api:" + endpoint.getHost() + ":" + model;
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        if (request.maxOutputTokens() > MAX_TOKENS) {
            throw failure(Kind.INVALID_OUTPUT, "Invalid policy LLM request limits or schema");
        }
        readObject(request.jsonSchema().getBytes(StandardCharsets.UTF_8));
        var body = OpenAiCompatibleProvider.chatPayload(json, model, request, jsonMode);
        dialect.shape(body);
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        Duration timeout = request.timeout().compareTo(MAX_TIMEOUT) > 0 ? MAX_TIMEOUT : request.timeout();
        JsonNode answer = readObject(LlmHttp.post(http, endpoint, key, payload, timeout));
        dialect.check(answer, model);
        return parse(answer, request.maxOutputTokens());
    }

    private LlmResponse parse(JsonNode root, int maxTokens) {
        JsonNode choices = root.path("choices");
        JsonNode choice = choices.path(0);
        JsonNode message = choice.path("message");
        String finish = choice.path("finish_reason").asText("");
        if ("length".equals(finish)) {
            throw failure(Kind.TRUNCATED, "Policy LLM hit the output token limit");
        }
        if ("content_filter".equals(finish) || message.hasNonNull("refusal")) {
            throw failure(Kind.REFUSED, "Policy LLM refused to complete the request");
        }
        JsonNode content = message.path("content");
        if (!choices.isArray() || choices.size() != 1 || !"stop".equals(finish) || !content.isTextual()
                || message.hasNonNull("tool_calls") || message.hasNonNull("function_call")) {
            throw failure(Kind.INVALID_OUTPUT, "Policy LLM returned an invalid completion");
        }
        JsonNode usage = root.path("usage");
        JsonNode outputTokens = usage.path("completion_tokens");
        String text = content.textValue();
        boolean overLimit = outputTokens.isIntegralNumber()
                && (!outputTokens.canConvertToInt() || outputTokens.intValue() > maxTokens);
        if (text.length() > MAX_TEXT_CHARS || overLimit) {
            // the policy analyzer reports this kind as LLM_TRUNCATED; the anomaly tells the ledger which of the two it was
            var reported = usageResponse("", "stop", usage);
            throw new LlmException(Kind.TRUNCATED, "Policy LLM answer exceeded the output limit", new LlmException.Usage(
                    reported.usageKnown() ? reported.inputTokens() : null, reported.usageKnown() ? reported.outputTokens() : null,
                    reported.reasoningTokens(), overLimit ? OpenAiCompatibleProvider.OUTPUT_OVER_LIMIT : null));
        }
        readObject(text.getBytes(StandardCharsets.UTF_8));
        return usageResponse(text, "stop", usage);
    }

    private JsonNode readObject(byte[] value) {
        try {
            JsonNode node = json.readTree(value);
            if (node != null && node.isObject()) {
                return node;
            }
        } catch (IOException e) {
            // JSON parse errors are deliberately replaced with a content-free message.
        }
        throw failure(Kind.INVALID_OUTPUT, "Policy LLM requires a single valid JSON object");
    }

    static LlmResponse usageResponse(String text, String finish, JsonNode usage) {
        int input = tokens(usage.path("prompt_tokens"));
        int output = tokens(usage.path("completion_tokens"));
        int reasoning = tokens(usage.path("completion_tokens_details").path("reasoning_tokens"));
        return new LlmResponse(text, Math.max(0, input), Math.max(0, output), finish, cost(usage.path("cost")),
                input >= 0 && output >= 0, reasoning < 0 ? null : reasoning);
    }

    private static int tokens(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() >= 0
                && node.intValue() <= MAX_USAGE_TOKENS ? node.intValue() : -1;
    }

    private static BigDecimal cost(JsonNode node) {
        if (node.isBigDecimal() || node.isIntegralNumber()) {
            BigDecimal amount = node.decimalValue();
            if (amount.signum() >= 0 && amount.scale() >= -6 && amount.scale() <= 12
                    && amount.precision() <= 18 && amount.compareTo(BigDecimal.valueOf(1_000)) <= 0) {
                return amount;
            }
        }
        return null;
    }

    static URI endpoint(String baseUrl) {
        if (baseUrl != null) {
            try {
                URI base = URI.create(baseUrl);
                String host = base.getHost();
                if (host != null && ("https".equalsIgnoreCase(base.getScheme())
                        || ("http".equalsIgnoreCase(base.getScheme()) && LOOPBACK.contains(host)))
                        && base.getUserInfo() == null && base.getQuery() == null && base.getFragment() == null) {
                    return URI.create(baseUrl.replaceFirst("/$", "") + "/chat/completions");
                }
            } catch (IllegalArgumentException e) {
                // Do not propagate a URI error that might contain credentials.
            }
        }
        throw new IllegalArgumentException("Set an HTTPS LLM base URL or an HTTP loopback fixture");
    }

    private static LlmException failure(Kind kind, String message) {
        return new LlmException(kind, message);
    }
}
