package com.thanhdatpb.listingguard.mcp;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The door of the remote mode (ADR-145): every request needs a good Cloudflare Access assertion, else it gets 401 and nothing
 * more, and a session belongs to the address that opened it. The plain header {@code Cf-Access-Authenticated-User-Email} is
 * never read. Nothing here is logged.
 */
final class AccessFilter implements Filter {

    /** The request attribute that holds the verified address. */
    static final String CALLER = "listing-guard.caller";

    private static final String ASSERTION = "Cf-Access-Jwt-Assertion";
    private static final String SESSION = "Mcp-Session-Id";

    private final AccessVerifier verifier;
    /**
     * Session id to the address that opened it.
     * shortcut: a few dozen bytes a session, kept until a restart; remove ended sessions if that ever matters.
     */
    private final Map<String, String> owners = new ConcurrentHashMap<>();

    AccessFilter(AccessVerifier verifier) {
        this.verifier = verifier;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest http = (HttpServletRequest) request;
        HttpServletResponse answer = (HttpServletResponse) response;
        String assertion = http.getHeader(ASSERTION);
        Optional<String> email = assertion == null ? Optional.empty() : verifier.email(assertion);
        if (email.isEmpty()) {
            answer.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        String session = http.getHeader(SESSION);
        // another person's session and a session this server does not know look the same: not found
        if (session != null && !email.get().equals(owners.get(session))) {
            answer.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        http.setAttribute(CALLER, email.get());
        chain.doFilter(http, binding(answer, email.get()));
    }

    /** Remembers the owner of a session at the moment the server names it, before any client can use it. */
    private HttpServletResponse binding(HttpServletResponse answer, String email) {
        return new HttpServletResponseWrapper(answer) {
            @Override
            public void setHeader(String name, String value) {
                bind(name, value);
                super.setHeader(name, value);
            }

            @Override
            public void addHeader(String name, String value) {
                bind(name, value);
                super.addHeader(name, value);
            }

            private void bind(String name, String value) {
                if (SESSION.equalsIgnoreCase(name)) {
                    owners.putIfAbsent(value, email);
                }
            }
        };
    }
}
