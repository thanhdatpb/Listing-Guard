package com.thanhdatpb.listingguard.api.ads;

import java.lang.annotation.*;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * The workspace and at least one ad product are on. A condition of its own, because a second {@code @ConditionalOnExpression} beside
 * {@code @AppNavEnabled} on one class is not read: only one of the two expressions would be evaluated.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Conditional(AdsEnabled.AnyProduct.class)
public @interface AdsEnabled {
    final class AnyProduct implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return context.getEnvironment().getProperty("listing-guard.workspace.enabled", Boolean.class, false)
                    && AdsProducts.anyEnabled(context.getEnvironment());
        }
    }
}
