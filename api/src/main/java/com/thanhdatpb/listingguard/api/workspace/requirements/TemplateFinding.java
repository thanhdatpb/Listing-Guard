package com.thanhdatpb.listingguard.api.workspace.requirements;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Optional;

/**
 * What a finding of the pack {@code template-requirements} stores in its {@code message} (ADR-071 §6): not a sentence but the facts, so the page can say
 * it in the language of the request and name the source ("Template X v3, sheet Data Definitions, chữ gốc 'Required'" or "Đánh dấu tay bởi ...: ...").
 * The facts are about the template (its column, its file name, its version, the word of the file or the words of the person); nothing of the listing's text.
 *
 * @param rule     {@code template_required_missing}, {@code template_invalid_value} or {@code template_conditional_review}
 * @param column   the header of the column, as the file wrote it
 * @param template the file name of the template (null when it has none)
 * @param version  the template's version
 * @param sheet    the sheet the level (or the list) was read from
 * @param raw      the word of the file, as it was written
 * @param by       the person who marked the column, null for a level read from the file
 * @param reason   the reason of that person
 * @param listFrom {@code VALIDATION} or {@code VALID_VALUES}: where the list of valid values came from (only for {@code template_invalid_value})
 */
public record TemplateFinding(String rule, String column, String template, int version, String sheet, String raw, String by, String reason, String listFrom) {

    public static final String PACK = "template-requirements";
    public static final String REQUIRED_MISSING = "template_required_missing";
    public static final String INVALID_VALUE = "template_invalid_value";
    public static final String CONDITIONAL_REVIEW = "template_conditional_review";
    private static final String PREFIX = "tpl1:";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** True for a message this class made. */
    public static boolean is(String message) {
        return message != null && message.startsWith(PREFIX);
    }

    public String encode() {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("r", rule).put("c", column).put("v", version);
        put(node, "t", template);
        put(node, "s", sheet);
        put(node, "w", raw);
        put(node, "b", by);
        put(node, "y", reason);
        put(node, "l", listFrom);
        try {
            return PREFIX + MAPPER.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void put(ObjectNode node, String key, String value) {
        if (value != null) {
            node.put(key, value);
        }
    }

    public static Optional<TemplateFinding> decode(String message) {
        if (!is(message)) {
            return Optional.empty();
        }
        try {
            var node = MAPPER.readTree(message.substring(PREFIX.length()));
            return Optional.of(new TemplateFinding(node.path("r").asText(), node.path("c").asText(), text(node, "t"), node.path("v").asInt(), text(node, "s"),
                    text(node, "w"), text(node, "b"), text(node, "y"), text(node, "l")));
        } catch (JsonProcessingException | RuntimeException e) {
            return Optional.empty();
        }
    }

    private static String text(com.fasterxml.jackson.databind.JsonNode node, String key) {
        return node.hasNonNull(key) ? node.get(key).asText() : null;
    }

    public boolean manual() {
        return by != null || reason != null;
    }
}
