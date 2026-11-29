package com.thanhdatpb.listingguard.api.workspace.family;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marks a bean that exists only while the Amazon product families are on (ADR-069): the workspace, the console and the unified listing page of ADR-068 are on
 * (the grid of a family is built from its test of unsaved text and its panel of findings) and {@code listing-guard.workspace.families.enabled} is true. With the flag
 * off none of these beans exists, V66 is neither read nor written, the new routes are a 404, and the list, the detail page and the editor are what they were.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.workspace.listing-page.enabled:false} && ${listing-guard.workspace.families.enabled:false}")
public @interface FamiliesEnabled {
}
