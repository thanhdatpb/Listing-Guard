package com.thanhdatpb.listingguard.api.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.llm.LlmRoutePolicy.Vendor;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import java.time.Duration;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What a vendor needs beyond the OpenAI-compatible body, and what its answer has to show (ADR-146). A route of any other vendor
 * sends the same body as before and its answer is not checked here.
 *
 * <p>OpenRouter: no fallback to another upstream provider, only providers that take every parameter and do not collect data, zero
 * data retention unless turned off, no plugin, and in free-only mode a price ceiling of zero. NVIDIA: nothing but the reasoning
 * switch.
 */
record VendorDialect(Vendor vendor, boolean freeOnly, boolean disableReasoning, boolean zeroDataRetention) {

    static final VendorDialect PLAIN = new VendorDialect(Vendor.OTHER, false, false, false);

    private static final Logger log = LoggerFactory.getLogger(VendorDialect.class);
    private static final Duration WRONG_MODEL_PAUSE = Duration.ofMinutes(10);
    private static final Duration CHARGED_PAUSE = Duration.ofHours(24);

    void shape(ObjectNode body) {
        if (vendor == Vendor.OPENROUTER) {
            ObjectNode routing = body.putObject("provider");
            routing.put("allow_fallbacks", false).put("require_parameters", true).put("data_collection", "deny");
            if (zeroDataRetention) {
                routing.put("zdr", true);
            }
            if (freeOnly) {
                routing.putObject("max_price").put("prompt", 0).put("completion", 0).put("request", 0).put("image", 0);
            }
            // An account can switch a plugin on by default; web search is paid.
            body.putArray("plugins").addObject().put("id", "web").put("enabled", false);
            if (disableReasoning) {
                body.putObject("reasoning").put("enabled", false);
            }
        } else if (vendor == Vendor.NVIDIA && disableReasoning) {
            body.putObject("chat_template_kwargs").put("enable_thinking", false);
        }
    }

    /** Refuses an answer of another model than the one asked for, and in free-only mode one that was charged. */
    void check(JsonNode root, String requested) {
        if (vendor == Vendor.OTHER) {
            return;
        }
        JsonNode cost = root.path("usage").path("cost");
        if (freeOnly && cost.isNumber() && cost.decimalValue().signum() > 0) {
            log.warn("An answer of a free-only {} route reports a cost above zero. The route waits {}; check the account.", vendor,
                    CHARGED_PAUSE);
            throw new LlmException(LlmException.Kind.BAD_STATUS, "LLM provider charged a free-only call", 402, CHARGED_PAUSE);
        }
        String served = root.path("model").asText("");
        if (!served.equals(requested) && !(vendor == Vendor.OPENROUTER && sameFreeModel(requested, served, cost))) {
            throw new LlmException(LlmException.Kind.BAD_STATUS, "LLM provider answered with another model", 0, WRONG_MODEL_PAUSE);
        }
    }

    /**
     * OpenRouter names a model also by its dated version. The free variant is the same model when the answer keeps {@code :free}, or,
     * without it, when the answer also reports a cost of exactly zero.
     */
    private static boolean sameFreeModel(String requested, String served, JsonNode cost) {
        if (!requested.endsWith(":free")) {
            return false;
        }
        var dated = Pattern.compile(Pattern.quote(requested.substring(0, requested.length() - 5)) + "(-\\d{8})?(:free)?")
                .matcher(served);
        return dated.matches() && (dated.group(2) != null || cost.isNumber() && cost.decimalValue().signum() == 0);
    }
}
