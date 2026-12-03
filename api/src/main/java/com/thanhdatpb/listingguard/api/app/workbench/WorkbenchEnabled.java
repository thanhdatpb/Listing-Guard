package com.thanhdatpb.listingguard.api.app.workbench;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * The split-pane workbench (ADR-081 §2): the workspace, the console and the background audit are on and
 * {@code listing-guard.workspace.workbench.enabled} is true. Otherwise no bean of it exists.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.workspace.audit.enabled:false} && ${listing-guard.workspace.workbench.enabled:false}")
public @interface WorkbenchEnabled {
}
