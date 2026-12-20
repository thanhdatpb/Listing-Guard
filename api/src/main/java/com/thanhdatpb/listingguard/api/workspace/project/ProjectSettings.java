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
    public static final String TRADEMARK_VERIFICATION = "trademark.verification";
    public enum TrademarkVerification { LEGACY, REQUIRE_COMPLETE_CATALOG }

    /** Whether a person has to confirm the printed design before a listing is approved or exported (ADR-107). */
    public static final String DESIGN_REVIEW = "design.review";
    public enum DesignReview { OFF, REQUIRE_CONFIRMATION }

    /** Whether a person may approve their own listing (read by the review, ADR-072). */
    public static final String REVIEW_SELF_APPROVE = "review.self-approve";

    /**
     * The Nice classes of the listings of a project whose product type says nothing (ADR-082 §1.2), as "25" or "16,21"; empty is not set. Neither in {@link #all()}
     * nor known to {@link #find}: the generic save needs the right to manage the project, which a lead does not have, so it has a save of its own.
     */
    public static final String DEFAULT_NICE_CLASSES = "trademark.default-nice-classes";
    public static final Definition DEFAULT_NICE_CLASSES_DEFINITION = new Definition(DEFAULT_NICE_CLASSES, Type.STRING, "", List.of());

    /**
     * The classes of a text: whole numbers from 1 to 45, none twice, separated by commas. Empty for blank text; absent when the text is anything else.
     */
    public static Optional<java.util.SortedSet<Integer>> niceClasses(String text) {
        java.util.SortedSet<Integer> classes = new java.util.TreeSet<>();
        if (text == null || text.isBlank()) {
            return Optional.of(classes);
        }
        for (String part : text.split(",", -1)) {
            String number = part.strip();
            if (!number.matches("[1-9][0-9]?") || Integer.parseInt(number) > 45 || !classes.add(Integer.parseInt(number))) {
                return Optional.empty();
            }
        }
        return Optional.of(classes);
    }

    /**
     * Whether the listings of the project go to a review before they are exported (ADR-072); true unless a project switches it off. Not in {@link #all()}: the settings
     * page shows it only where the review exists (the projects, the families and the listing page are on).
     */
    public static final String REVIEW_REQUIRED = "review.required";
    public static final Definition REVIEW_REQUIRED_DEFINITION = new Definition(REVIEW_REQUIRED, Type.BOOLEAN, "true", List.of());

    /**
     * The pattern of the SKU of a parent and of a child of a project (ADR-070): text with tokens ({@code {BRAND}{MM}{YY}{SEQ:2}}, {@code {PARENT}N{CHILD}}); empty means
     * the project has none and a SKU is typed or made the way it always was. They are settings of the project but are not in {@link #all()}: the SKU patterns have a
     * page of their own (with the tokens, the preview and the checks) and the generic list of settings does not show them.
     */
    public static final String SKU_PARENT_PATTERN = "sku.parent-pattern";
    public static final String SKU_CHILD_PATTERN = "sku.child-pattern";

    /**
     * Whether the board of the project (ADR-074) shows its figures person by person (each seller's sets, changes asked and waiting times); true unless the project
     * switches it off. Only an OWNER and a lead see the board. Not in {@link #all()}: the settings page shows it only where the dashboards are on.
     */
    public static final String DASHBOARD_PEOPLE = "dashboard.show-people";
    public static final Definition DASHBOARD_PEOPLE_DEFINITION = new Definition(DASHBOARD_PEOPLE, Type.BOOLEAN, "true", List.of());

    private static final Map<String, Definition> KNOWN = new LinkedHashMap<>();
    private static final Map<String, Definition> PATTERNS = new LinkedHashMap<>();

    static {
        add(new Definition(EXPORT_PERMISSION, Type.ENUM, OWNER_AFTER_APPROVAL, List.of(OWNER_AFTER_APPROVAL, LEAD_ONLY, ANY_SELLER)));
        add(new Definition(TRADEMARK_VERIFICATION, Type.ENUM, TrademarkVerification.LEGACY.name(),
                List.of(TrademarkVerification.LEGACY.name(), TrademarkVerification.REQUIRE_COMPLETE_CATALOG.name())));
        add(new Definition(DESIGN_REVIEW, Type.ENUM, DesignReview.OFF.name(),
                List.of(DesignReview.OFF.name(), DesignReview.REQUIRE_CONFIRMATION.name())));
        add(new Definition(REVIEW_SELF_APPROVE, Type.BOOLEAN, "false", List.of()));
        PATTERNS.put(SKU_PARENT_PATTERN, new Definition(SKU_PARENT_PATTERN, Type.STRING, "", List.of()));
        PATTERNS.put(SKU_CHILD_PATTERN, new Definition(SKU_CHILD_PATTERN, Type.STRING, "", List.of()));
        PATTERNS.put(REVIEW_REQUIRED, REVIEW_REQUIRED_DEFINITION);
        PATTERNS.put(DASHBOARD_PEOPLE, DASHBOARD_PEOPLE_DEFINITION);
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
        Definition known = KNOWN.get(key);
        return Optional.ofNullable(known != null ? known : PATTERNS.get(key));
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
