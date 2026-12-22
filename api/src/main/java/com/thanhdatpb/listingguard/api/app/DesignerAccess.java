package com.thanhdatpb.listingguard.api.app;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * A person who only checks designs (ADR-111: a MEMBER who is a DESIGNER in a project and sees no project) reaches "Kiểm thiết kế" and the shell around it,
 * nothing else: no listing, check, export, setting or page of the Console, whatever its own check would say. Each handler of the design check still holds its
 * tenant and project scope. A person with any other role is not touched here.
 */
@Configuration
public class DesignerAccess implements WebMvcConfigurer {

    /** The shell: who is signed in, the menu and the words. */
    private static final Set<String> SHELL = Set.of("/app-api/me", "/app-api/nav", "/app-api/messages");
    private static final String API = "/app-api/design-checks";
    private static final String SCREEN = "/app/design-check";

    private final ConsoleAccountRoles roles;
    private final ObjectProvider<ProjectAccess> projects;

    DesignerAccess(ConsoleAccountRoles roles, ObjectProvider<ProjectAccess> projects) {
        this.roles = roles;
        this.projects = projects;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String path = request.getRequestURI().substring(request.getContextPath().length());
                String pattern = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
                boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
                // the page of the app is the same for every address: its root, its files and the one screen are theirs, as the shell and the API of the check
                boolean theirs = read && SHELL.contains(pattern) || pattern.equals(API) || pattern.startsWith(API + "/")
                        || read && (path.equals("/app") || path.equals("/app/") || path.equals("/app/index.html") || path.startsWith("/app/assets/")
                        || path.equals(SCREEN) || path.startsWith(SCREEN + "/"));
                if (theirs || !designerOnly()) {
                    return true;
                }
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
        }).addPathPatterns("/app-api", "/app-api/**", "/console", "/console/**", "/app", "/app/**");
    }

    private boolean designerOnly() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof ConsoleUser user)) {
            return false;
        }
        ProjectAccess rules = projects.getIfAvailable();
        if (rules == null) {
            return false;
        }
        // read once for the request, as every page reads it
        Optional<ConsoleAccount> account = roles.account(user);
        if (account.isEmpty() || account.get().getRole() != ConsoleRole.MEMBER) {
            return false;
        }
        ConsoleAccount found = account.get();
        return rules.designerOnly(new Actor(found.getId(), found.getClientId(), found.getEmail(), false, ConsoleRole.MEMBER));
    }
}
