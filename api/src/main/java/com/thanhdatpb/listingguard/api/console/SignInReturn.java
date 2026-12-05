package com.thanhdatpb.listingguard.api.console;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * The way back after signing in (ADR-080 decision 11): the page a person was reading, given as {@code next}. Only a page of this application is
 * taken: a path under {@code /console} or {@code /app} written with letters, digits, {@code _} and {@code -}, with any query. A host, a scheme,
 * {@code //}, a backslash, a dot segment or an encoded character in the path is refused. The address is kept in the browser's session, never in
 * the e-mailed link.
 */
public final class SignInReturn {

    private static final String NEXT = SignInReturn.class.getName() + ".next";
    private static final int MAX = 2048;
    /** The path alone is constrained, apart from the query: nothing in a query can change the host of a path that starts like this. */
    private static final String PAGE = "/(?:app|console)(?:/[A-Za-z0-9_-]+)*/?";

    private SignInReturn() {
    }

    /**
     * The address to go back to, or empty when {@code next} is not a page of this application. The root of the console is written with its slash:
     * the Cloudflare Access sign-in redirects {@code /console} to {@code /console/} and would drop a query on the way.
     */
    public static Optional<String> safe(String next) {
        if (next == null || next.length() > MAX || next.chars().anyMatch(c -> c < 32 || c == 127 || c == '\\')) {
            return Optional.empty();
        }
        String path = next.split("[?#]", 2)[0];
        if (!path.matches(PAGE)) {
            return Optional.empty();
        }
        return Optional.of("/console".equals(path) ? "/console/" + next.substring(path.length()) : next);
    }

    /**
     * The page a browser asked for without a session: a navigation (a GET that asks for HTML, not an htmx request) to a page other than the
     * plain root of the console, which has its own landing by role.
     */
    public static Optional<String> requested(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        if (!"GET".equals(request.getMethod()) || accept == null || !accept.contains("text/html") || request.getHeader("HX-Request") != null) {
            return Optional.empty();
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String query = request.getQueryString();
        if (query == null && ("/console".equals(path) || "/console/".equals(path))) {
            return Optional.empty();
        }
        return safe(query == null ? path : path + "?" + query);
    }

    /** The address of the sign-in page that brings the person back to the page of {@code request}. */
    public static String signInAddress(HttpServletRequest request) {
        return requested(request).map(next -> "/login?next=" + URLEncoder.encode(next, StandardCharsets.UTF_8)).orElse("/login");
    }

    /** Keeps {@code next} for after the sign-in when it is safe; otherwise what was kept stays. */
    static void remember(HttpServletRequest request, String next) {
        safe(next).ifPresent(path -> request.getSession(true).setAttribute(NEXT, path));
    }

    static Optional<String> kept(HttpSession session) {
        return session != null && session.getAttribute(NEXT) instanceof String next ? safe(next) : Optional.empty();
    }

    /** What was kept, once. */
    static Optional<String> take(HttpSession session) {
        Optional<String> next = kept(session);
        if (session != null) {
            session.removeAttribute(NEXT);
        }
        return next;
    }
}
