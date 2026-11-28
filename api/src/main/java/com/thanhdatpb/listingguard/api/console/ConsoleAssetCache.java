package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.brand.BrandAssets;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The cache of the files the console pages load (ADR-065): the scripts and the style sheets of {@code /console/} and the htmx file of {@code /console/vendor/}. A request that
 * carries {@code ?v=} with the version of the build ({@link BrandAssets#version()}, a hash of those very files) is answered "public, one year, immutable", like the files of
 * {@code /brand/} ({@code BrandResources}); a request without it, or with another version, is answered {@code no-cache}: the browser may keep the file but asks the server
 * (a 304 with the ETag) each time. So the long cache is safe: the address of a file changes whenever the file does. The pages write the version on every address they
 * can; the classic console's check page and the shared htmx fragment keep the addresses they had (the golden files of ADR-064 hold them byte for byte), so they revalidate.
 * The HTML of a page is never cached: its controller answers {@code no-store}.
 */
@Configuration
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ConsoleAssetCache implements WebMvcConfigurer {

    static final String LONG = CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable().getHeaderValue();
    static final String REVALIDATE = CacheControl.noCache().getHeaderValue();

    private final BrandAssets assets;

    public ConsoleAssetCache(BrandAssets assets) {
        this.assets = assets;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())) {
                    response.setHeader(HttpHeaders.CACHE_CONTROL, assets.version().equals(request.getParameter("v")) ? LONG : REVALIDATE);
                }
                return true;
            }
        }).addPathPatterns("/console/*.js", "/console/*.css", "/console/js/*.js", "/console/css/**", "/console/vendor/**");
    }
}
