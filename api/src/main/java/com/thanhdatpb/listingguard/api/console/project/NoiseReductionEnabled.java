package com.thanhdatpb.listingguard.api.console.project;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;

/** The bean exists only while {@code listing-guard.trademark.noise-reduction.enabled} is on (ADR-082). */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnBooleanProperty("listing-guard.trademark.noise-reduction.enabled")
@interface NoiseReductionEnabled {
}
