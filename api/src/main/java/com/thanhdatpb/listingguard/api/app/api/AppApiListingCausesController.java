package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingCausesScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingCausesView.CauseKeep;
import com.thanhdatpb.listingguard.api.app.listings.ListingCausesView.Causes;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * What is left to do on the page of a listing or a set, by cause (ADR-125): {@code GET /app-api/listings/{id}/causes} and {@code POST .../causes/keep}, which leaves a
 * "Nên xem" as it is with a reason. A cause is replaced or filled in through {@code POST /app-api/listings/{id}/operation}. Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingCausesController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingCausesScreen> screens;

    AppApiListingCausesController(AppApiSupport support, ObjectProvider<ListingCausesScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/{id}/causes", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Causes>> listingCauses(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().causes(viewer, id).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/causes/keep", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> keepListingCause(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id,
                                                                         @RequestBody CauseKeep given) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().keep(viewer, id, given).orElseThrow(support::missing), request);
    }

    private ListingCausesScreen screen() {
        ListingCausesScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
