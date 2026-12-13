package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingHistoryScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingHistoryView;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The history of a listing or of a set (ADR-094, step 7e): the versions and the comparison of two of them, or the saves of a set, and putting a version back.
 * A restore a person can act on is an answer; a listing they may not see is a 404 and one they may not change a 403. Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingHistoryController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingHistoryScreen> screens;

    AppApiListingHistoryController(AppApiSupport support, ObjectProvider<ListingHistoryScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/{id}/history", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingHistoryView.History>> readListingHistory(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                               @PathVariable UUID id, @RequestParam(required = false) Long from,
                                                                               @RequestParam(required = false) Long to, @RequestParam(required = false) UUID save) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().read(viewer, id, from, to, save).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/restore", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> restoreListingVersion(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                              @PathVariable UUID id, @RequestBody ListingHistoryView.Restore body) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().restore(viewer, id, body).orElseThrow(support::missing), request);
    }

    private ListingHistoryScreen screen() {
        ListingHistoryScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
