package com.thanhdatpb.listingguard.api.workspace.alerts;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * A bean that exists only while the trademark alerts work by project (ADR-077): the workspace, the Console, the background audit and the projects on, and
 * {@code listing-guard.workspace.alerts.mode=project}. The alerts are recorded whether or not the e-mail is on; the e-mail keeps its own switch.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.workspace.audit.enabled:false} && ${listing-guard.workspace.projects.enabled:false} "
        + "&& '${listing-guard.workspace.alerts.mode:legacy}'.equalsIgnoreCase('project')")
public @interface ProjectAlertsEnabled {
}
