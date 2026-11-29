package com.thanhdatpb.listingguard.api.workspace.requirements;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marks a bean that exists only while the template requirements are on (ADR-071): the workspace is on and
 * {@code listing-guard.workspace.template-requirements.enabled} is true. With the flag off none of these beans exists, no table of V68 is read or written, the
 * tab and its routes are a 404 and the audit, the gate, the export and every page are what they were, byte for byte.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.workspace.template-requirements.enabled:false}")
public @interface TemplateRequirementsEnabled {
}
