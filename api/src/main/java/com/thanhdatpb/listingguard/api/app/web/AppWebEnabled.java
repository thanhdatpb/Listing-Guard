package com.thanhdatpb.listingguard.api.app.web;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.app.web.enabled:false}")
public @interface AppWebEnabled {
}
