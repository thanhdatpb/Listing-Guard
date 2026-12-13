package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView;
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
 * The children of a set (ADR-094, step 7d): {@code /customize} (the Customize rows, and copying one to the others), {@code /children} (the steps of adding
 * children and the write) and {@code /stop}. A result a person can act on is in the answer; a set they may not see is a 404 and one they may not change a 403.
 * Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingVariationsController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingVariationsScreen> screens;

    AppApiListingVariationsController(AppApiSupport support, ObjectProvider<ListingVariationsScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/{id}/customize", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingVariationsView.Customize>> readListingCustomize(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                      @PathVariable UUID id) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().customize(viewer, id).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/customize", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingVariationsView.CustomizeAnswer>> copyListingCustomize(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                            @PathVariable UUID id,
                                                                                            @RequestBody ListingVariationsView.CustomizeChange change) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().copy(viewer, id, change).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/{id}/children", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingVariationsView.Children>> readListingChildren(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                    @PathVariable UUID id, @RequestParam(required = false) String sample) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().children(viewer, id, sample).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/children/plan", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingVariationsView.Plan>> planListingChildren(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                @PathVariable UUID id, @RequestBody ListingVariationsView.ChildrenBody body) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().plan(viewer, id, body).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/children", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingVariationsView.Created>> createListingChildren(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                     @PathVariable UUID id, @RequestBody ListingVariationsView.ChildrenBody body) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().create(viewer, id, body).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/stop", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> stopListingChildren(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                            @PathVariable UUID id, @RequestBody ListingVariationsView.StopChange change) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().stop(viewer, id, change).orElseThrow(support::missing), request);
    }

    private ListingVariationsScreen screen() {
        ListingVariationsScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
