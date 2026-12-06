package com.thanhdatpb.listingguard.api.app.web;

import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService.NavQuery;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.servlet.support.RequestContextUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

@Controller
@Hidden
class AppWebController {

    static final String POLICY = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; "
            + "connect-src 'self'; font-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'";
    private static final String RESOURCES = "META-INF/resources/app/";
    private static final CacheControl ASSETS = CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable();
    private final ObjectProvider<AppWebNav> nav;

    private final Environment environment;

    private final ObjectProvider<ViewerResolver> viewers;

    AppWebController(ObjectProvider<AppWebNav> nav, Environment environment, ObjectProvider<ViewerResolver> viewers) {
        this.nav = nav;
        this.environment = environment;
        this.viewers = viewers;
    }

    @GetMapping({"/app", "/app/{*path}"})
    String page(HttpServletRequest request, HttpServletResponse response, @PathVariable(required = false) String path,
                @AuthenticationPrincipal ConsoleUser user) {
        if (nav.getIfAvailable() == null) {
            return "redirect:/console";
        }
        if (path != null && (path.startsWith("/assets/") || path.substring(path.lastIndexOf('/') + 1).contains("."))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if ("/_styleguide".equals(path)) {
            if (user == null) {
                return "redirect:/login?next=/app/_styleguide";
            }
            if (viewers.getObject().of(user, RequestContextUtils.getLocale(request))
                    .filter(ScreenAccess::appStyleGuide).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
        }
        if ("/keywords".equals(path)) {
            // the old name of the keyword check: its tab in "Kiểm nhanh" (ADR-086)
            String query = request.getQueryString();
            return "redirect:/app/check/keywords" + (query == null ? "" : "?" + query);
        }
        var route = AppWebRoutes.forPath(path);
        if (route != null && !route.enabled(environment)) {
            var project = NavQuery.of(request.getParameter("project")).project();
            String classic = route.classicPath();
            return "redirect:" + classic + (project == null ? "" : (classic.contains("?") ? "&" : "?") + "project=" + project);
        }
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("Content-Security-Policy", POLICY);
        return "forward:/app/index.html";
    }

    @GetMapping(path = "/app/index.html", produces = "text/html")
    ResponseEntity<Resource> index(HttpServletRequest request) {
        return resource(request, "index.html", CacheControl.noCache());
    }

    @GetMapping("/app/assets/{name:[a-zA-Z0-9_.-]+}")
    ResponseEntity<Resource> asset(HttpServletRequest request, @PathVariable String name) {
        if (!name.matches(".+-[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9]+")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return resource(request, "assets/" + name, ASSETS);
    }

    private ResponseEntity<Resource> resource(HttpServletRequest request, String name, CacheControl cache) {
        if (nav.getIfAvailable() == null) {
            return ResponseEntity.status(HttpStatus.FOUND).header("Location", request.getContextPath() + "/console").build();
        }
        Resource file = new ClassPathResource(RESOURCES + name);
        if (!file.exists()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok().cacheControl(cache).header("Content-Security-Policy", POLICY)
                .contentType(MediaTypeFactory.getMediaType(file).orElse(MediaType.APPLICATION_OCTET_STREAM)).body(file);
    }
}
