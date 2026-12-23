package com.thanhdatpb.listingguard.api.app;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** The dedicated console account can reach only investigation surfaces. Each handler still enforces its project and object scope. */
@Configuration
public class TrademarkReviewerAccess implements WebMvcConfigurer {

    private static final Set<String> READ = Set.of(
            "/app-api/me", "/app-api/nav", "/app-api/messages", "/app-api/search",
            "/app-api/listings", "/app-api/listings/export", "/app-api/listings/{id}", "/app-api/listings/{id}/history", "/app-api/listings/{id}/design",
            "/app-api/listings/{id}/images", "/app-api/listings/{id}/images/{assetId}/file", "/app-api/listings/{id}/findings/{rowId}",
            "/app-api/listings/{id}/preview", "/app-api/trademark", "/app-api/trademark/export", "/app-api/review", "/app-api/review/{id}",
            "/app-api/review/{id}/panel", "/app-api/settings/audit");
    private static final Set<String> WRITE = Set.of(
            "/app-api/trademark/report", "/app-api/review/{id}/changes", "/app-api/review/{id}/comments",
            // asking the USPTO about a finding they read changes nothing of the client's (ADR-113)
            "/app-api/trademark/uspto-check", "/app-api/listings/{id}/findings/{rowId}/uspto-check");

    private final ConsoleAccountRoles roles;

    TrademarkReviewerAccess(ConsoleAccountRoles roles) {
        this.roles = roles;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                if (authentication == null || !(authentication.getPrincipal() instanceof ConsoleUser user)
                        || roles.account(user).map(account -> account.getRole()).orElse(null) != ConsoleRole.TRADEMARK_REVIEWER) {
                    return true;
                }
                String pattern = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
                boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
                if ((read && READ.contains(pattern)) || ("POST".equals(request.getMethod()) && WRITE.contains(pattern))) {
                    return true;
                }
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
        }).addPathPatterns("/app-api", "/app-api/**", "/console", "/console/**");
    }
}
