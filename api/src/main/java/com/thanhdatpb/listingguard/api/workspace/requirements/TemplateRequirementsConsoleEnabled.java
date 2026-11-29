package com.thanhdatpb.listingguard.api.workspace.requirements;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/** The template requirements (ADR-071) and the Console: the beans of the tab "Yêu cầu của template" and its routes. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.workspace.template-requirements.enabled:false}")
public @interface TemplateRequirementsConsoleEnabled {
}
