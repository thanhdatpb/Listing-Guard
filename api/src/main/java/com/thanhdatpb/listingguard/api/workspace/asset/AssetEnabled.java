package com.thanhdatpb.listingguard.api.workspace.asset;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * A bean that exists only while the image store of the listings is on (ADR-081 §1.4): {@code listing-guard.workspace.assets.enabled}, with the workspace
 * and the Console. While it is off no bean of it exists and every path of it is a 404.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} "
        + "&& ${listing-guard.workspace.assets.enabled:false}")
public @interface AssetEnabled {
}
