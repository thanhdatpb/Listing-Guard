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
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;

/**
 * An OpenAI-compatible Chat Completions endpoint (ADR-036 item 1): Groq, Cloudflare Workers AI and Google Gemini all answer
 * {@code POST {base-url}/chat/completions} with {@code Authorization: Bearer <key>}. Temperature 0, one request, no retry.
 *
 * <p>The key is sent in the header only. No message of an exception carries the key, a prompt, a response body or listing text:
 * a failure says the status or the kind and nothing else, with the token counts an answer reported. {@code response_format:
 * json_object} is sent unless {@code jsonMode} is off (a vendor that rejects it); the caller validates the JSON in any case.
 *
 * <p>A call is two steps: {@link #exchange} sends and reads, {@link #accept} applies the rules. {@link #complete} does both; a
 * measurement takes them apart, so it can read an answer the application refuses (AI-INT04).
 */
public final class OpenAiCompatibleProvider implements LlmProvider {

    /** Anomaly codes of a refused answer, as the ledger stores them. */
    static final String OUTPUT_OVER_LIMIT = "OUTPUT_OVER_LIMIT";
    static final String INCONSISTENT_USAGE = "INCONSISTENT_USAGE";
    static final String SERVED_MODEL_MISMATCH = "SERVED_MODEL_MISMATCH";

    private static final Pattern DATE_SUFFIX = Pattern.compile("-\\d{4}-?\\d{2}-?\\d{2}");

    /**
     * An answer as the vendor sent it, before the application's rules.
     *
     * @param response        the text, the counts and the served model; an empty text when the answer was cut before any
     * @param consistentUsage false when a gateway's own counts contradict each other; always true for a normal vendor
     */
    public record Exchange(LlmResponse response, boolean consistentUsage) {
    }

    // A reported cost has a fraction, and the ledger takes it only as a decimal.
    private final ObjectMapper json = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private final HttpClient http;
    private final String id;
    private final URI endpoint;
    private final String model;
    private final String key;
    private final boolean jsonMode;
    private final VendorDialect dialect;
    private final Double temperature;
    private final boolean strictUsage;

    public OpenAiCompatibleProvider(String id, String baseUrl, String model, String key, boolean jsonMode) {
        this(id, baseUrl, model, key, jsonMode, VendorDialect.PLAIN);
    }

    OpenAiCompatibleProvider(String id, String baseUrl, String model, String key, boolean jsonMode, VendorDialect dialect) {
        this(id, baseUrl, model, key, jsonMode, dialect, Duration.ofSeconds(5), 0.0, false);
    }

    OpenAiCompatibleProvider(String id, String baseUrl, String model, String key, boolean jsonMode, VendorDialect dialect,
                             Duration connectTimeout, Double temperature, boolean strictUsage) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("The API key of LLM provider '" + id + "' is empty");
        }
        this.id = id;
        this.endpoint = ApiLlmProvider.endpoint(baseUrl);
        this.model = model;
        this.key = key.strip();
        this.jsonMode = jsonMode;
        this.dialect = dialect;
        this.temperature = temperature;
        this.strictUsage = strictUsage;
        this.http = HttpClient.newBuilder().connectTimeout(connectTimeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /** The unverified custom gateway with its strict rules, for the synthetic staging runners only. */
    public static OpenAiCompatibleProvider custom(CustomLlmProperties settings, String model) {
        return new OpenAiCompatibleProvider(CustomLlmProperties.ID, settings.baseUrl(), model, settings.key(), settings.jsonMode(),
                VendorDialect.PLAIN, settings.connectTimeout(), settings.temperature(), true);
    }

    @Override
    public String modelId() {
        return id + ":" + model;
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        return accept(exchange(request), request.maxOutputTokens());
    }

    /** One request and its answer. A refusal or an answer without text fails here already. */
    public Exchange exchange(LlmRequest request) {
        ObjectNode body = chatPayload(json, model, request, jsonMode, temperature);
        if (strictUsage) {
            body.put("stream", false);
        }
        dialect.shape(body);
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        return read(LlmHttp.post(http, endpoint, key, payload, request.timeout()));
    }

    /**
     * What the application takes of an answer. A cut answer is {@code TRUNCATED}; one whose report cannot be true, or says that it
     * passed the limit asked for, is {@code INVALID_OUTPUT}. A refused answer keeps its counts for the ledger.
     */
    public LlmResponse accept(Exchange exchange, int maxTokens) {
        LlmResponse answer = exchange.response();
        if ("length".equals(answer.finishReason())) {
            throw refused(LlmException.Kind.TRUNCATED, "LLM provider " + id + " cut the answer at the token limit", answer, null);
        }
        if (answer.outputTokens() > maxTokens) {
            // the limit is not waived: nothing was cut, but an answer that says it ignored the limit is not used
            throw refused(LlmException.Kind.INVALID_OUTPUT, "LLM provider exceeded the output token limit", answer, OUTPUT_OVER_LIMIT);
        }
        if (!exchange.consistentUsage()) {
            throw refused(LlmException.Kind.INVALID_OUTPUT, "LLM provider reported inconsistent token usage", answer, INCONSISTENT_USAGE);
        }
        String served = answer.servedModel();
        if (strictUsage && served != null && !served.isBlank() && !sameModel(model, served)) {
            throw refused(LlmException.Kind.INVALID_OUTPUT, "LLM provider answered with another model", answer, SERVED_MODEL_MISMATCH);
        }
        return answer;
    }

    static ObjectNode chatPayload(ObjectMapper json, String model, LlmRequest request, boolean jsonMode) {
        return chatPayload(json, model, request, jsonMode, 0.0);
    }

    private static ObjectNode chatPayload(ObjectMapper json, String model, LlmRequest request, boolean jsonMode, Double temperature) {
        ObjectNode body = json.createObjectNode();
        body.put("model", model);
        if (temperature != null) {
            body.put("temperature", temperature);
        }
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

    /** The model asked for, its name without a route suffix such as {@code :medium}, or that name with a release date. */
    static boolean sameModel(String requested, String served) {
        int colon = requested.indexOf(':');
        String name = colon < 0 ? requested : requested.substring(0, colon);
        return served.equals(requested) || served.equals(name)
                || served.startsWith(name) && DATE_SUFFIX.matcher(served.substring(name.length())).matches();
    }

    private Exchange read(byte[] body) {
        JsonNode root;
        try {
            root = strictUsage ? json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(body) : json.readTree(body);
        } catch (IOException e) {
            throw new LlmException(LlmException.Kind.BAD_STATUS, "LLM provider " + id + " returned an answer that is not JSON");
        }
        if (root == null) {
            throw new LlmException(LlmException.Kind.BAD_STATUS, "LLM provider " + id + " returned no answer text");
        }
        dialect.check(root, model);
        JsonNode choice = root.path("choices").path(0);
        JsonNode message = choice.path("message");
        String finish = choice.path("finish_reason").asText("");
        JsonNode content = message.path("content");
        boolean text = content.isTextual();
        JsonNode usage = root.path("usage");
        var answer = ApiLlmProvider.usageResponse(text ? content.textValue() : "", finish, usage);
        if ("content_filter".equals(finish) || message.hasNonNull("refusal")) {
            throw refused(LlmException.Kind.REFUSED, "LLM provider refused the request", answer, null);
        }
        if (!"length".equals(finish) && (!text || strictUsage && content.textValue().isBlank())) {
            throw refused(LlmException.Kind.BAD_STATUS, "LLM provider " + id + " returned no answer text", answer, null);
        }
        boolean consistent = !strictUsage || consistent(usage, answer);
        if (strictUsage) {
            // Gateway usage is self-reported. It carries no trusted billing information.
            answer = new LlmResponse(answer.text(), answer.inputTokens(), answer.outputTokens(), finish, null,
                    answer.usageKnown(), answer.reasoningTokens());
        }
        return new Exchange(answer.servedBy(root.path("model").asText(null)), consistent);
    }

    private static boolean consistent(JsonNode usage, LlmResponse answer) {
        if (usage.isMissingNode() || usage.isNull() || usage.isObject() && usage.isEmpty()) {
            return true;
        }
        JsonNode total = usage.path("total_tokens");
        JsonNode reasoning = usage.path("completion_tokens_details").path("reasoning_tokens");
        return answer.usageKnown()
                && (total.isMissingNode() || total.isIntegralNumber() && total.canConvertToLong()
                && total.longValue() == (long) answer.inputTokens() + answer.outputTokens())
                && (reasoning.isMissingNode()
                || answer.reasoningTokens() != null && answer.reasoningTokens() <= answer.outputTokens());
    }

    /** A failure that keeps what the answer reported; an anomaly is also logged, without content. */
    private LlmException refused(LlmException.Kind kind, String message, LlmResponse answer, String anomaly) {
        if (anomaly != null) {
            LoggerFactory.getLogger(LlmClient.AUDIT_LOGGER).info("llm_token_anomaly provider={} category={}", id, anomaly);
        }
        return new LlmException(kind, message, new LlmException.Usage(answer.usageKnown() ? answer.inputTokens() : null,
                answer.usageKnown() ? answer.outputTokens() : null, answer.reasoningTokens(), anomaly));
    }
}
