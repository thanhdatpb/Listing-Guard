package com.thanhdatpb.listingguard.api.app;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * The app frame of ADR-080 (UI-1): the menu by role and {@code /app-api}. It takes effect only while {@code listing-guard.app.nav.enabled} is true and the console it
 * frames exists: the Console, the listing workspace and the projects on, in the console mode {@code workspace}. The roles of the menu are the project roles, so
 * without projects there is nothing to build it from; the classic console never reads the flag.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression(AppNavEnabled.EXPRESSION)
public @interface AppNavEnabled {

    String EXPRESSION = "${listing-guard.app.nav.enabled:false} && ${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false} "
            + "&& ${listing-guard.workspace.projects.enabled:false} && '${listing-guard.console.mode:classic}'.trim().equalsIgnoreCase('workspace')";
}
