package com.thanhdatpb.listingguard.api.console;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

public final class CloudflareAccessAuthenticationFilter extends OncePerRequestFilter {
    private final CloudflareAccessLoginService login;
    private final ConsoleProperties properties;
    private final boolean appWeb;
    private final HttpSessionSecurityContextRepository repository = new HttpSessionSecurityContextRepository();

    public CloudflareAccessAuthenticationFilter(CloudflareAccessLoginService login, ConsoleProperties properties, boolean appWeb) {
        this.login = login;
        this.properties = properties;
        this.appWeb = appWeb;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String consolePath = request.getContextPath() + "/console";
        if (properties.cloudflareAccessEnabled() && request.getRequestURI().equals(consolePath)) {
            response.sendRedirect(consolePath + "/");
            return;
        }
        String path = request.getRequestURI();
        String appPath = request.getContextPath() + "/app";
        boolean consolePage = path.startsWith(consolePath + "/");
        boolean appPage = appWeb && (path.equals(appPath) || path.startsWith(appPath + "/") && !path.startsWith(appPath + "/assets/"));
        if (properties.cloudflareAccessEnabled() && (consolePage || appPage)
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String assertion = request.getHeader("Cf-Access-Jwt-Assertion");
            var user = login.authenticate(assertion);
            if (user.isPresent()) {
                var session = request.getSession(true);
                request.changeSessionId();
                SignInSession.signedIn(session);
                SignInReturn.take(session);
                if (path.equals(consolePath + "/") && "GET".equals(request.getMethod()) && request.getParameter("view") == null) {
                    SignInSession.arrived(session);
                }
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user.get(), null,
                        List.of(new SimpleGrantedAuthority("ROLE_CONSOLE"))));
                SecurityContextHolder.setContext(context);
                repository.saveContext(context, request, response);
            } else if (consolePage || !properties.magicLinkEnabled() || assertion != null && !assertion.isBlank()) {
                // for the page that answers: who was refused, when Access named somebody, and where they were going
                SignInSession.refused(request, login.verifiedEmail(assertion).orElse(null));
                SignInReturn.requested(request).ifPresent(next -> SignInReturn.remember(request, next));
                response.sendRedirect("/login?access=denied");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
