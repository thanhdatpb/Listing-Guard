package com.thanhdatpb.listingguard.api.workspace.review;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * A bean of the review workflow (ADR-072). It exists only where its parts exist: the workspace, the projects (the roles and the setting), the listing page and the
 * Amazon families (the unit of a review is a set, or a listing on its own page), in the Console. Whether a listing is reviewed is then the setting
 * {@code review.required} of its project, true unless the project switches it off; without these beans, or with the setting false, nothing changes.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} && ${listing-guard.workspace.projects.enabled:false} "
        + "&& ${listing-guard.workspace.listing-page.enabled:false} && ${listing-guard.workspace.families.enabled:false}")
public @interface ReviewEnabled {
}
