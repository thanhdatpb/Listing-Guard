package com.thanhdatpb.listingguard.api.ads;

import java.lang.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@ConditionalOnProperty(name = {"listing-guard.workspace.enabled", "listing-guard.ads.sp.enabled"}, havingValue = "true")
public @interface AdsEnabled {}
