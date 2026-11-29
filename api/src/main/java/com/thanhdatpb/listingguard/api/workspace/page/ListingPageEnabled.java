package com.thanhdatpb.listingguard.api.workspace.page;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marks a bean that exists only while the unified listing page is on (ADR-068): the workspace and the console are on and
 * {@code listing-guard.workspace.listing-page.enabled} is true. With the flag off none of these beans exists, V65 is neither read nor written, the new
 * routes are a 404 and the detail and edit pages are what they were.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.workspace.listing-page.enabled:false}")
public @interface ListingPageEnabled {
}
