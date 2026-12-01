package com.thanhdatpb.listingguard.api.workspace.dashboard;

import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marks a bean of the portfolio and project dashboards (ADR-074). It exists only where the work queue does (ADR-073: the boards count its groups and open its
 * pages) and {@code listing-guard.workspace.dashboards.enabled} is true. With the flag off none of these beans exists, the tables of V71 stay empty and unread,
 * the new routes are a 404 and every page is what it was.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression(QueueEnabled.EXPRESSION + " && ${listing-guard.workspace.dashboards.enabled:false}")
public @interface DashboardsEnabled {
}
