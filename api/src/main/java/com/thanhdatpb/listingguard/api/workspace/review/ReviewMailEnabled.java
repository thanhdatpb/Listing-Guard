package com.thanhdatpb.listingguard.api.workspace.review;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/** A bean of the review's e-mails (ADR-072 §7): the review and {@code listing-guard.workspace.review.email.enabled}, off by default. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} && ${listing-guard.workspace.projects.enabled:false} "
        + "&& ${listing-guard.workspace.listing-page.enabled:false} && ${listing-guard.workspace.families.enabled:false} "
        + "&& ${listing-guard.workspace.review.email.enabled:false}")
public @interface ReviewMailEnabled {
}
