package com.thanhdatpb.listingguard.api.security;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

final class ConsoleDenialLogFilter extends OncePerRequestFilter {

    static final String REASON = ConsoleDenialLogFilter.class.getName() + ".reason";
    private static final Logger log = LoggerFactory.getLogger(ConsoleDenialLogFilter.class);
    private static final String MESSAGE = "Console request denied requestId={} method={} path={} accountId={} role={} status={} reason={}";

    private final ConsoleAccountRoles roles;

    ConsoleDenialLogFilter(ConsoleAccountRoles roles) {
        this.roles = roles;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        chain.doFilter(request, response);
        int status = response.getStatus();
        if (status != 403 && status != 404) {
            return;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String root = path.equals("/console") || path.startsWith("/console/") ? "/console"
                : path.equals("/app-api") || path.startsWith("/app-api/") ? "/app-api" : null;
        if (root == null) {
            return;
        }

        // Route patterns omit user-supplied path variables. An unmapped suffix may contain arbitrary private data.
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String route = pattern != null && pattern.toString().startsWith(root) && !pattern.toString().contains("*")
                ? pattern.toString() : root + (path.equals(root) ? "" : "/{unmapped}");
        Optional<ConsoleAccount> account = account();
        Object reason = request.getAttribute(REASON);
        var event = status == 403 ? log.atWarn() : log.atInfo();
        event.log(MESSAGE, MDC.get(Problems.REQUEST_ID_MDC_KEY), request.getMethod(), route,
                account.map(ConsoleAccount::getId).orElse(null), account.map(ConsoleAccount::getRole).orElse(null), status,
                reason == null ? status == 403 ? "forbidden" : "not-found" : reason);
    }

    private Optional<ConsoleAccount> account() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof ConsoleUser user) {
            try {
                return roles.account(user);
            } catch (DataAccessException ignored) {
                // A failed diagnostic lookup must leave the original HTTP response intact.
            }
        }
        return Optional.empty();
    }
}
