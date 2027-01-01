package com.thanhdatpb.listingguard.api.llm;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * An OpenAI-compatible Chat Completions endpoint (ADR-036 item 1): Groq, Cloudflare Workers AI and Google Gemini all answer
 * {@code POST {base-url}/chat/completions} with {@code Authorization: Bearer <key>}. Temperature 0, one request, no retry.
 *
 * <p>The key is sent in the header only. No message of an exception carries the key, a prompt, a response body or listing text:
 * a failure says the status or the kind and nothing else. {@code response_format: json_object} is sent unless {@code jsonMode} is
 * off (a vendor that rejects it); the caller validates the JSON in any case.
 */
public final class OpenAiCompatibleProvider implements LlmProvider {

    // A reported cost has a fraction, and the ledger takes it only as a decimal.
    private final ObjectMapper json = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String id;
    private final URI endpoint;
    private final String model;
    private final String key;
    private final boolean jsonMode;
    private final VendorDialect dialect;

    public OpenAiCompatibleProvider(String id, String baseUrl, String model, String key, boolean jsonMode) {
        this(id, baseUrl, model, key, jsonMode, VendorDialect.PLAIN);
    }

    OpenAiCompatibleProvider(String id, String baseUrl, String model, String key, boolean jsonMode, VendorDialect dialect) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("The API key of LLM provider '" + id + "' is empty");
        }
        this.id = id;
        this.endpoint = ApiLlmProvider.endpoint(baseUrl);
        this.model = model;
        this.key = key.strip();
        this.jsonMode = jsonMode;
        this.dialect = dialect;
    }

    @Override
    public String modelId() {
        return id + ":" + model;
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        ObjectNode body = chatPayload(json, model, request, jsonMode);
        dialect.shape(body);
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        return parse(LlmHttp.post(http, endpoint, key, payload, request.timeout()), request.maxOutputTokens());
    }

    static ObjectNode chatPayload(ObjectMapper json, String model, LlmRequest request, boolean jsonMode) {
        ObjectNode body = json.createObjectNode();
        body.put("model", model);
        body.put("temperature", 0);
        body.put("max_tokens", request.maxOutputTokens());
        if (jsonMode) {
            body.putObject("response_format").put("type", "json_object");
        }
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system")
                .put("content", request.system() + "\n\nAnswer with one JSON object that matches this JSON Schema:\n"
                        + request.jsonSchema());
        messages.addObject().put("role", "user").put("content", request.user());
        return body;
    }

    private LlmResponse parse(byte[] body, int maxTokens) {
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (IOException e) {
            throw new LlmException(LlmException.Kind.BAD_STATUS, "LLM provider " + id + " returned an answer that is not JSON");
        }
        if (root != null) {
            dialect.check(root, model);
        }
        JsonNode choice = root == null ? null : root.path("choices").path(0);
        JsonNode message = choice == null ? null : choice.path("message");
        if (choice != null && ("content_filter".equals(choice.path("finish_reason").asText()) || message.hasNonNull("refusal"))) {
            throw new LlmException(LlmException.Kind.REFUSED, "LLM provider refused the request");
        }
        JsonNode content = message == null ? null : message.path("content");
        if (content == null || !content.isTextual()) {
            throw new LlmException(LlmException.Kind.BAD_STATUS, "LLM provider " + id + " returned no answer text");
        }
        String finish = choice.path("finish_reason").asText("");
        if ("length".equals(finish)) {
            throw new LlmException(LlmException.Kind.TRUNCATED, "LLM provider " + id + " cut the answer at the token limit");
        }
        var answer = ApiLlmProvider.usageResponse(content.textValue(), finish, root.path("usage"));
        if (answer.outputTokens() > maxTokens) {
            throw new LlmException(LlmException.Kind.TRUNCATED, "LLM provider exceeded the output token limit");
        }
        return answer.servedBy(root.path("model").asText(null));
    }
}
