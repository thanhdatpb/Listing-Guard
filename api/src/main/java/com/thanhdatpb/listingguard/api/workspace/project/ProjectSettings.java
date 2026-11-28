package com.thanhdatpb.listingguard.api.workspace.project;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The settings a project knows (ADR-066). A setting is a key, a type and a default; later changes add keys here and never a column. The value of a
 * key that was never set is its default, so a project without a row behaves as the default says. A value is checked against the type and, for an
 * ENUM, against its list.
 */
public final class ProjectSettings {

    public enum Type {
        STRING, BOOLEAN, INTEGER, ENUM
    }

    /** @param allowed the values of an ENUM, empty for the other types */
    public record Definition(String key, Type type, String defaultValue, List<String> allowed) {
    }

    /** Who exports a listing (ADR-066 §3): the person responsible for it once it is approved, the lead only, or any seller of the project. */
    public static final String EXPORT_PERMISSION = "export.permission";
    public static final String OWNER_AFTER_APPROVAL = "OWNER_AFTER_APPROVAL";
    public static final String LEAD_ONLY = "LEAD_ONLY";
    public static final String ANY_SELLER = "ANY_SELLER";
    /** Whether a person may approve their own listing (the review flow of a later change reads it; this change only stores it). */
    public static final String REVIEW_SELF_APPROVE = "review.self-approve";

    private static final Map<String, Definition> KNOWN = new LinkedHashMap<>();

    static {
        add(new Definition(EXPORT_PERMISSION, Type.ENUM, OWNER_AFTER_APPROVAL, List.of(OWNER_AFTER_APPROVAL, LEAD_ONLY, ANY_SELLER)));
        add(new Definition(REVIEW_SELF_APPROVE, Type.BOOLEAN, "false", List.of()));
    }

    private ProjectSettings() {
    }

    private static void add(Definition definition) {
        KNOWN.put(definition.key(), definition);
    }

    public static List<Definition> all() {
        return List.copyOf(KNOWN.values());
    }

    public static Optional<Definition> find(String key) {
        return Optional.ofNullable(KNOWN.get(key));
    }

    /** The value as it is stored for this definition, or empty when the text does not fit its type. */
    public static Optional<String> normalize(Definition definition, String text) {
        String value = text == null ? "" : text.strip();
        return switch (definition.type()) {
            case BOOLEAN -> "true".equalsIgnoreCase(value) || "on".equalsIgnoreCase(value) ? Optional.of("true")
                    : "false".equalsIgnoreCase(value) || "off".equalsIgnoreCase(value) || value.isEmpty() ? Optional.of("false") : Optional.empty();
            case INTEGER -> {
                try {
                    yield Optional.of(String.valueOf(Integer.parseInt(value)));
                } catch (NumberFormatException e) {
                    yield Optional.empty();
                }
            }
            case ENUM -> definition.allowed().contains(value.toUpperCase(java.util.Locale.ROOT)) ? Optional.of(value.toUpperCase(java.util.Locale.ROOT))
                    : Optional.empty();
            case STRING -> value.length() <= 500 ? Optional.of(value) : Optional.empty();
        };
    }
}
