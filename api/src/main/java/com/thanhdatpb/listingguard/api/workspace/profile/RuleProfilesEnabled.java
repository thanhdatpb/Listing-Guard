package com.thanhdatpb.listingguard.api.workspace.profile;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marks a bean that exists only while the rule profiles are on (ADR-067): the workspace and the projects are on and
 * {@code listing-guard.workspace.rule-profiles.enabled} is true. With the flag off none of these beans exists, no table of V64 is read or written
 * and the console path of the profiles is a 404.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.workspace.projects.enabled:false} "
        + "&& ${listing-guard.workspace.rule-profiles.enabled:false}")
public @interface RuleProfilesEnabled {
}
