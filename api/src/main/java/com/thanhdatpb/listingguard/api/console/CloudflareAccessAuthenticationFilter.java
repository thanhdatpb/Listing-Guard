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
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CloudflareAccessAuthenticationFilter.class);
    private static final java.util.concurrent.atomic.AtomicLong LAST_MISSING_ASSERTION_LOG = new java.util.concurrent.atomic.AtomicLong();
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
            if (path.equals(consolePath + "/") && (assertion == null || assertion.isBlank())) {
                long now = System.currentTimeMillis();
                long previous = LAST_MISSING_ASSERTION_LOG.get();
                if (now - previous >= 60_000 && LAST_MISSING_ASSERTION_LOG.compareAndSet(previous, now)) {
                    log.info("sign-in: /console/ arrived without an Access assertion; check that the Access application covers /console/*");
                }
            }
            var user = login.authenticate(assertion);
            if (user.isPresent()) {
                var session = request.getSession(true);
                request.changeSessionId();
                SignInSession.signedIn(session);
                // The sign-in button always goes through the console root, which Access covers; the page the person was going to is where
                // they are sent from here (ADR-108), so an Access application that covers only /console/* does not strand them.
                java.util.Optional<String> next = SignInReturn.take(session);
                boolean root = path.equals(consolePath + "/") && "GET".equals(request.getMethod()) && request.getParameter("view") == null;
                boolean forward = root && next.filter(target -> !target.startsWith("/console")).isPresent();
                if (root && !forward) {
                    SignInSession.arrived(session);
                }
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user.get(), null,
                        List.of(new SimpleGrantedAuthority("ROLE_CONSOLE"))));
                SecurityContextHolder.setContext(context);
                repository.saveContext(context, request, response);
                if (forward) {
                    response.sendRedirect(request.getContextPath() + next.get());
                    return;
                }
            } else if (consolePage || !properties.magicLinkEnabled() || assertion != null && !assertion.isBlank()) {
                SignInReturn.requested(request).ifPresent(next -> SignInReturn.remember(request, next));
                java.util.Optional<String> verified = login.verifiedEmail(assertion);
                if (verified.isPresent()) {
                    // somebody Access named, whom the console refuses: the page names them
                    SignInSession.refused(request, verified.get());
                    response.sendRedirect("/?access=denied");
                } else if (assertion != null && !assertion.isBlank()) {
                    // an assertion that could not be verified (expired, wrong audience): the card says it could not sign in
                    SignInSession.refused(request, null);
                    SignInSession.unverified(request);
                    response.sendRedirect("/?access=denied");
                } else {
                    // no assertion at all is a first arrival, not a failure: the plain card, with no error
                    response.sendRedirect(request.getContextPath() + "/");
                }
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
