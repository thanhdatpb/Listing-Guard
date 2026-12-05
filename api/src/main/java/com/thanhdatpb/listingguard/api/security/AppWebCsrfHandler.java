package com.thanhdatpb.listingguard.api.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.util.function.Supplier;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;

/** The SPA sends the same masked session token as the form pages, in a header. */
final class AppWebCsrfHandler implements CsrfTokenRequestHandler {

    private final XorCsrfTokenRequestAttributeHandler masked = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> token) {
        masked.handle(request, response, token);
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!path.equals("/app-api") && !path.startsWith("/app-api/")) {
            return masked.resolveCsrfTokenValue(request, token);
        }
        // The console's Thymeleaf forms keep using their request parameter. The app API requires a header.
        return masked.resolveCsrfTokenValue(new HttpServletRequestWrapper(request) {
            @Override
            public String getParameter(String name) {
                return null;
            }
        }, token);
    }
}
