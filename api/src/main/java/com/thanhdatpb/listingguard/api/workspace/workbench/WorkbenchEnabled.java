package com.thanhdatpb.listingguard.api.workspace.workbench;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marks a bean that exists only while the split-pane Workbench is on (ADR-081 §2.1): the workspace, the Console, the background audit and the unified listing page
 * (whose test of unsaved text, limiter and feedback the Workbench reuses) are on, and {@code listing-guard.workspace.workbench.enabled} is true. With the flag off
 * none of these beans exists, every {@code /console/workbench/**} address is a 404, no Alpine file is served and every page is what it was.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.workspace.audit.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false} "
        + "&& ${listing-guard.workspace.workbench.enabled:false}")
public @interface WorkbenchEnabled {
}
