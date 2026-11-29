package com.thanhdatpb.listingguard.api.workspace.requirements;

import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The template requirements (ADR-071). Off by default.
 *
 * @param enabled           whether the requirements are read, stored and applied; needs the workspace
 * @param definitionSheets  the names of the sheet that defines the fields of a template ({@code Data Definitions})
 * @param fieldHeaders      the titles of the column of the definition sheet that holds a field's name
 * @param levelHeaders      the titles of the column that holds its requirement level ({@code Required?})
 * @param validValuesSheets the names of the sheet that lists valid values ({@code Valid Values})
 * @param requiredWords     the words that mean "required"
 * @param conditionalWords  the words that mean "required under a condition"
 * @param recommendedWords  the words that mean "preferred"
 * @param optionalWords     the words that mean "optional"
 * @param cacheSize         how many templates' requirements are kept in memory (the audit of a listing reads them from there, not from the file)
 * @param cacheTtl          how long they are kept before they are read from the table again (a change made by this process is seen at once)
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.template-requirements")
public record TemplateRequirementProperties(@DefaultValue("false") boolean enabled,
                                            @DefaultValue("Data Definitions") List<String> definitionSheets,
                                            @DefaultValue({"Field Name", "Attribute Name", "Attribute", "Field"}) List<String> fieldHeaders,
                                            @DefaultValue({"Required?", "Required", "Requirement", "Requirement Level"}) List<String> levelHeaders,
                                            @DefaultValue("Valid Values") List<String> validValuesSheets,
                                            @DefaultValue("Required") List<String> requiredWords,
                                            @DefaultValue({"Conditionally Required", "Conditional"}) List<String> conditionalWords,
                                            @DefaultValue({"Preferred", "Desired", "Recommended"}) List<String> recommendedWords,
                                            @DefaultValue("Optional") List<String> optionalWords,
                                            @DefaultValue("256") int cacheSize,
                                            @DefaultValue("60s") java.time.Duration cacheTtl) {

    public TemplateRequirementProperties {
        if (cacheSize < 1) {
            throw new IllegalArgumentException("listing-guard.workspace.template-requirements.cache-size must be at least 1.");
        }
        if (cacheTtl == null || cacheTtl.isNegative()) {
            throw new IllegalArgumentException("listing-guard.workspace.template-requirements.cache-ttl must not be negative.");
        }
    }

    /** What to look for in a template file. */
    public TemplateRequirements.Config config() {
        return new TemplateRequirements.Config(definitionSheets, fieldHeaders, levelHeaders, validValuesSheets, requiredWords, conditionalWords,
                recommendedWords, optionalWords);
    }

    /** The defaults, for a command or a test that has no Spring context. */
    public static TemplateRequirementProperties defaults() {
        return new TemplateRequirementProperties(false, List.of("Data Definitions"), List.of("Field Name", "Attribute Name", "Attribute", "Field"),
                List.of("Required?", "Required", "Requirement", "Requirement Level"), List.of("Valid Values"), List.of("Required"),
                List.of("Conditionally Required", "Conditional"), List.of("Preferred", "Desired", "Recommended"), List.of("Optional"), 256,
                java.time.Duration.ofSeconds(60));
    }
}
