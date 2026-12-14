package com.thanhdatpb.listingguard.api.app.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The old Console addresses answer {@code 301} to the page of the app that does the same ({@link LegacyRedirects}). A filter, not a controller, so that
 * the few static files of the sign-in pages that still live under {@code /console} are served as before. Only a read is moved; a write to a Console address
 * finds nothing.
 */
@Configuration
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class LegacyRedirectFilter {

    @Bean
    public FilterRegistrationBean<OncePerRequestFilter> legacyRedirects() {
        OncePerRequestFilter filter = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
                String path = request.getRequestURI().substring(request.getContextPath().length());
                boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
                Optional<LegacyRedirects.Moved> moved = read ? LegacyRedirects.of(path, request.getQueryString()) : Optional.empty();
                if (moved.isEmpty()) {
                    chain.doFilter(request, response);
                    return;
                }
                response.setStatus(HttpServletResponse.SC_MOVED_PERMANENTLY);
                response.setHeader(HttpHeaders.LOCATION, request.getContextPath() + moved.get().location());
                response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            }
        };
        FilterRegistrationBean<OncePerRequestFilter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/console", "/console/*");
        // after the security chain (order -100): somebody who is not signed in meets the sign-in first and comes back to the address that was asked for
        registration.setOrder(-99);
        return registration;
    }
}
