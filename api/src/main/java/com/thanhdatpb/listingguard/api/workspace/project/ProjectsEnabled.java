package com.thanhdatpb.listingguard.api.workspace.project;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marks a bean that exists only while the projects are on (ADR-066): the workspace is on and
 * {@code listing-guard.workspace.projects.enabled} is true. With the flag off none of these beans exists, no table of V63 is read or written
 * and every console path of the projects is a 404.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.workspace.projects.enabled:false}")
public @interface ProjectsEnabled {
}
