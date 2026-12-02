package com.thanhdatpb.listingguard.api.console;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.WebContext;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.web.servlet.JakartaServletWebApplication;

/**
 * The HTML error page of the workspace console (ADR-075). It answers only a browser that opens a page: a GET of {@code /console} that accepts {@code text/html} and is
 * not an htmx request. The status stays what it was; every other request keeps the RFC 7807 problem. The classic console is not changed.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ConsoleErrorPage {

    private final ConsoleMode mode;
    private final SpringTemplateEngine templates;
    private final String assetVersion;

    /** The app frame of ADR-080: this page is rendered outside the controller advices, so it asks for itself. */
    private final org.springframework.beans.factory.ObjectProvider<AppNavAdvice> frame;

    public ConsoleErrorPage(ConsoleMode mode, SpringTemplateEngine templates, com.thanhdatpb.listingguard.api.brand.BrandAssets assets,
                            org.springframework.beans.factory.ObjectProvider<AppNavAdvice> frame) {
        this.mode = mode;
        this.templates = templates;
        this.assetVersion = assets.version();
        this.frame = frame;
    }

    /** The page for this request, or empty when the answer stays the problem of the API. */
    public Optional<ResponseEntity<Object>> of(HttpServletRequest request, HttpServletResponse response, HttpStatusCode status, Object requestId) {
        return of(request, response, status, requestId, LocaleContextHolder.getLocale());
    }

    /** The same in a language the caller read itself: for a filter, which runs before the language of a request is set. */
    Optional<ResponseEntity<Object>> of(HttpServletRequest request, HttpServletResponse response, HttpStatusCode status, Object requestId,
                                        java.util.Locale locale) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String accept = request.getHeader(HttpHeaders.ACCEPT);
        if (!mode.workspace() || !"GET".equals(request.getMethod()) || !(path.equals("/console") || path.startsWith("/console/"))
                || accept == null || !accept.contains(MediaType.TEXT_HTML_VALUE) || request.getHeader("HX-Request") != null) {
            return Optional.empty();
        }
        WebContext context = new WebContext(JakartaServletWebApplication.buildApplication(request.getServletContext()).buildExchange(request, response),
                locale);
        context.setVariable("assetVersion", assetVersion);
        context.setVariable("appShell", frame.getIfAvailable() != null);
        context.setVariable("status", String.valueOf(status.value()));
        // 403 and 404 say the same sentence on purpose: a page that is not yours reads like one that does not exist
        boolean missing = status.value() == 404 || status.value() == 403;
        context.setVariable("titleKey", missing ? "page.error.missing.title" : status.is5xxServerError() ? "page.error.server.title" : "page.error.request.title");
        context.setVariable("textKey", missing ? "page.error.missing.text" : status.is5xxServerError() ? "page.error.server.text" : "page.error.request.text");
        context.setVariable("path", request.getRequestURI());
        context.setVariable("requestId", requestId);
        return Optional.of(ResponseEntity.status(status).contentType(new MediaType(MediaType.TEXT_HTML, java.nio.charset.StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore()).body((Object) templates.process("console/error", context)));
    }
}
