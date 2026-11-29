package com.thanhdatpb.listingguard.api.workspace.page;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/** {@link ListingPageEnabled} and the background audit (ADR-061): what checks a draft or takes feedback on a finding needs the audit's services. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.workspace.listing-page.enabled:false} && ${listing-guard.workspace.audit.enabled:false}")
public @interface ListingPageAuditEnabled {
}
