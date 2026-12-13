package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.CheckHistoryScreen;
import com.thanhdatpb.listingguard.api.app.listings.CheckHistoryView.Page;
import com.thanhdatpb.listingguard.api.app.listings.CheckHistoryView.Result;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** "Kiểm nhanh · Lịch sử" on {@code /app-api/check/history}: the stored checks and the findings of one. Off with the flag of Quick Check. */
@RestController
@RequestMapping("/app-api/check/history")
@AppNavEnabled
class AppApiCheckHistoryController {

    private final AppApiSupport support;
    private final ObjectProvider<CheckHistoryScreen> screens;
    private final boolean flag;

    AppApiCheckHistoryController(AppApiSupport support, ObjectProvider<CheckHistoryScreen> screens,
                                 @Value("${listing-guard.app.quick-check.enabled:false}") boolean flag) {
        this.support = support;
        this.screens = screens;
        this.flag = flag;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Page>> page(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                           @RequestParam(required = false) String period, @RequestParam(defaultValue = "") String status,
                                           @RequestParam(defaultValue = "") String marketplace, @RequestParam(defaultValue = "") String checker,
                                           @RequestParam(defaultValue = "") String sku, @RequestParam(defaultValue = "0") int page) {
        CheckHistoryScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.page(viewer, period, status, marketplace, checker, sku, page), request);
    }

    @GetMapping(path = "/{pack}/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Result>> open(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable String pack,
                                             @PathVariable UUID id) {
        CheckHistoryScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.open(viewer, pack, id), request);
    }

    private CheckHistoryScreen screen() {
        CheckHistoryScreen screen = flag ? screens.getIfAvailable() : null;
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
