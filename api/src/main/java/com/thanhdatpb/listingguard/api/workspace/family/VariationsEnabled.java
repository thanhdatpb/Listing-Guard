package com.thanhdatpb.listingguard.api.workspace.family;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marks a bean that exists only while the family SKU patterns, the added variations, the export of a family and the screen of unexported changes are on
 * (ADR-070): the Amazon product families (ADR-069) and the projects (ADR-066, a pattern belongs to a project) are on and
 * {@code listing-guard.workspace.families.variations.enabled} is true. With the flag off none of these beans exists, V67 is neither read nor written, the new routes
 * are a 404 and the family page, the list and the export are what they were.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.workspace.listing-page.enabled:false} && ${listing-guard.workspace.families.enabled:false} "
        + "&& ${listing-guard.workspace.projects.enabled:false} && ${listing-guard.workspace.families.variations.enabled:false}")
public @interface VariationsEnabled {
}
