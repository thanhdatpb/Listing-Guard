package com.thanhdatpb.listingguard.api.workspace.queue;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marks a bean of the work queue, the impact preview, the bulk fixes and the evidence drawer (ADR-073). It exists only where its parts exist: the workspace in the
 * Console, the projects, the background audit, the listing page, the Amazon families with their variations (what was not exported yet), and
 * {@code listing-guard.workspace.queue.enabled}. With the flag off none of these beans exists, V70's columns stay null and its tables empty, the new routes are a
 * 404 and every page is what it was, byte for byte.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression(QueueEnabled.EXPRESSION)
public @interface QueueEnabled {

    String EXPRESSION = "${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} && ${listing-guard.workspace.projects.enabled:false} "
            + "&& ${listing-guard.workspace.audit.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false} "
            + "&& ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.families.variations.enabled:false} "
            + "&& ${listing-guard.workspace.queue.enabled:false}";
}
