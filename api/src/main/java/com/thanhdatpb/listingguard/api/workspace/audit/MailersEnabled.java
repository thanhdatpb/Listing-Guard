package com.thanhdatpb.listingguard.api.workspace.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/** A mailer exists while one of the two kinds of e-mail is on: the alerts of the background audit (ADR-061) or the e-mails of the review (ADR-072). */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ((${listing-guard.workspace.audit.enabled:false} && ${listing-guard.workspace.alerts.email.enabled:false}) "
        + "|| (${listing-guard.workspace.projects.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false} "
        + "&& ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.review.email.enabled:false}))")
public @interface MailersEnabled {
}
