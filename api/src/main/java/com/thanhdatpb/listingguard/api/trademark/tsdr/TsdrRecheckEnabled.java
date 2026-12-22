package com.thanhdatpb.listingguard.api.trademark.tsdr;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * A bean that exists only while people may ask for the USPTO status of a mark a finding names (ADR-113): the workspace and the Console on, and
 * {@code listing-guard.trademark.tsdr.recheck.enabled}. Off, there is no button, no request, no worker and no call.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.trademark.tsdr.recheck.enabled:false}")
public @interface TsdrRecheckEnabled {
}
