package com.thanhdatpb.listingguard.api.workspace.workbench;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Binds {@link WorkbenchProperties}, only while the Workbench is on (ADR-081 §2.1). */
@Configuration(proxyBeanMethods = false)
@WorkbenchEnabled
@EnableConfigurationProperties(WorkbenchProperties.class)
public class WorkbenchConfig {
}
