package com.thanhdatpb.listingguard.api.console;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Signs out a session that began before the password of its account was last set (ADR-108). The epoch a session signed in under travels in its
 * {@link ConsoleUser}; the account's own epoch is read with the account, which the request reads anyway for its role (ADR-031), so the check
 * adds no statement to a page that already asks. The session is ended and the request goes on as one with no session: a page is sent to the
 * sign-in page, a call of {@code /app-api} is answered 401, and neither carries any error text. The session that set the password has the new
 * epoch and stays signed in.
 */
public final class SessionEpochFilter extends OncePerRequestFilter {

    private final ConsoleAccountRoles roles;

    public SessionEpochFilter(ConsoleAccountRoles roles) {
        this.roles = roles;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // the files of the app are public and carry no session data
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.startsWith("/app/assets/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof ConsoleUser user
                && roles.account(user).map(account -> account.getSessionEpoch() != user.sessionEpoch()).orElse(false)) {
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            SecurityContextHolder.clearContext();
        }
        chain.doFilter(request, response);
    }
}
