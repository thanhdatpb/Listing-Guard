package com.thanhdatpb.listingguard.api.app.web;

import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewScreen;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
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

    static final String POLICY = AppWebPolicy.VALUE;
    private static final String RESOURCES = "META-INF/resources/app/";
    private static final CacheControl ASSETS = CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable();
    private final ObjectProvider<AppWebNav> nav;

    private final Environment environment;

    private final ObjectProvider<ViewerResolver> viewers;

    private final ObjectProvider<ScreenAccess> screens;

    private final ObjectProvider<ListingPreviewScreen> previews;

    AppWebController(ObjectProvider<AppWebNav> nav, Environment environment, ObjectProvider<ViewerResolver> viewers, ObjectProvider<ScreenAccess> screens,
                     ObjectProvider<ListingPreviewScreen> previews) {
        this.previews = previews;
        this.screens = screens;
        this.nav = nav;
        this.environment = environment;
        this.viewers = viewers;
    }

    @GetMapping({"/app", "/app/{*path}"})
    String page(HttpServletRequest request, HttpServletResponse response, @PathVariable(required = false) String path,
                @AuthenticationPrincipal ConsoleUser user) {
        if (nav.getIfAvailable() == null) {
            // the Console sends its addresses here (ADR-094), so somebody signed in is told that the screens are off, never sent back
            return user == null ? "redirect:/console" : "forward:/login/app-off";
        }
        if (path != null && (path.startsWith("/assets/") || path.substring(path.lastIndexOf('/') + 1).contains("."))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if ("/_styleguide".equals(path)) {
            if (user == null) {
                return "redirect:/?next=%2Fapp%2F_styleguide";
            }
            if (viewers.getObject().of(user, RequestContextUtils.getLocale(request))
                    .filter(ScreenAccess::appStyleGuide).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
        }
        if (("/ads".equals(path) || path != null && path.startsWith("/ads/")) && !com.thanhdatpb.listingguard.api.ads.AdsProducts.anyEnabled(environment)) {
            // switched off (ADR-097): the screen is not there, as its menu entry and its API are not
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if ("/design-check".equals(path) || path != null && path.startsWith("/design-check/")) {
            // switched off (ADR-111): the screen is not there, as its menu entry and its API are not; on, it is a 403 for whom it is not
            ScreenAccess access = screens.getIfAvailable();
            if (access == null || !access.designCheck()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            if (user != null && viewers.getObject().of(user, RequestContextUtils.getLocale(request))
                    .filter(viewer -> access.open(viewer, com.thanhdatpb.listingguard.api.app.ScreenId.DESIGN_CHECK)).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
        }
        if ("/keywords".equals(path)) {
            // the old name of the keyword check: its tab in "Kiểm nhanh" (ADR-086)
            String query = request.getQueryString();
            return "redirect:/app/check/keywords" + (query == null ? "" : "?" + query);
        }
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("Content-Security-Policy", POLICY);
        return "forward:/app/index.html";
    }

    @GetMapping(path = "/app/index.html", produces = "text/html")
    ResponseEntity<Resource> index(HttpServletRequest request) {
        return resource(request, "index.html", CacheControl.noCache());
    }

    /** The page that draws the preview of a listing, inside a page of the app and for people who signed in (ADR-121). It holds no listing: the page around it sends one. */
    @GetMapping(path = AppWebPolicy.FRAME_PATH, produces = "text/html")
    ResponseEntity<Resource> previewFrame(HttpServletRequest request) {
        if (previews.getIfAvailable() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return resource(request, "preview.html", CacheControl.noCache(), AppWebPolicy.FRAME_VALUE);
    }

    @GetMapping("/app/assets/{name:[a-zA-Z0-9_.-]+}")
    ResponseEntity<Resource> asset(HttpServletRequest request, @PathVariable String name) {
        if (!name.matches(".+-[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9]+")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return resource(request, "assets/" + name, ASSETS);
    }

    private ResponseEntity<Resource> resource(HttpServletRequest request, String name, CacheControl cache) {
        return resource(request, name, cache, POLICY);
    }

    private ResponseEntity<Resource> resource(HttpServletRequest request, String name, CacheControl cache, String policy) {
        if (nav.getIfAvailable() == null) {
            return ResponseEntity.status(HttpStatus.FOUND).header("Location", request.getContextPath() + "/console").build();
        }
        Resource file = new ClassPathResource(RESOURCES + name);
        if (!file.exists()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok().cacheControl(cache).header("Content-Security-Policy", policy)
                .contentType(MediaTypeFactory.getMediaType(file).orElse(MediaType.APPLICATION_OCTET_STREAM)).body(file);
    }
}
