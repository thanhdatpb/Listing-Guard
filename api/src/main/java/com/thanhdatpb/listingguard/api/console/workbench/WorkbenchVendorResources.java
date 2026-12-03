package com.thanhdatpb.listingguard.api.console.workbench;

import com.thanhdatpb.listingguard.api.workspace.workbench.WorkbenchEnabled;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Serves Alpine.js, the Workbench's second third-party script (ADR-081 §2.3), from its WebJar inside the jar: no CDN and no copy in the repository, like htmx
 * ({@link com.thanhdatpb.listingguard.api.console.ConsoleVendorResources}). Only while the Workbench is on, so with the flag off the address is a 404. It sits under
 * {@code /console/}, so it is behind the console's sign-in.
 *
 * <p>{@link #ALPINE_VERSION} must equal the {@code alpinejs.version} property of {@code api/pom.xml} (a test holds it and checks that the file is on the class path).
 */
@Configuration
@WorkbenchEnabled
public class WorkbenchVendorResources implements WebMvcConfigurer {

    public static final String ALPINE_VERSION = "3.17.5";

    /** The folder of the WebJar that holds {@code cdn.min.js}, the standard build (ADR-081 Đã quyết 6). */
    public static final String ALPINE_LOCATION = "classpath:/META-INF/resources/webjars/alpinejs/" + ALPINE_VERSION + "/dist/";

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/console/vendor/alpine/**").addResourceLocations(ALPINE_LOCATION);
    }
}
