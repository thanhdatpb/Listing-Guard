package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.overview.OverviewScreen;
import com.thanhdatpb.listingguard.api.app.overview.OverviewViews;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /app-api/overview}: the board of the projects a person leads (ADR-074). With the flag of the screen off, without the boards, for a
 * person who leads no project and for a project they do not lead, the answer is 404.
 */
@RestController
@RequestMapping("/app-api/overview")
@AppNavEnabled
class AppApiOverviewController {

    private final AppApiSupport support;
    private final ObjectProvider<OverviewScreen> screens;

    AppApiOverviewController(AppApiSupport support, ObjectProvider<OverviewScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<OverviewViews.View>> overview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                             @RequestParam(required = false) String project,
                                                             @RequestParam(required = false) String days) {
        OverviewScreen screen = screens.getIfAvailable();
        if (screen == null || !screen.enabled()) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.read(viewer.actor(), project, days).orElseThrow(support::missing), request);
    }
}
