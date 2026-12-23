package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Making listings (ADR-094, step 7f): {@code /new} (the form of a new listing and making it, also of a design the person was given, ADR-124) and {@code /clone}
 * (what a clone would write, and writing it). A
 * refusal a person can act on is in the answer; an account or a listing they may not see is a 404 and one they may not write to a 403. Internal like the rest of
 * {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingCreateController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingCreateScreen> screens;

    AppApiListingCreateController(AppApiSupport support, ObjectProvider<ListingCreateScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/new", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingCreateView.NewForm>> readNewListing(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                          @RequestParam(required = false) String account,
                                                                          @RequestParam(required = false) String design) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().form(viewer, account, design).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/new", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingCreateView.Made>> createListing(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                      @RequestBody ListingCreateView.NewBody body) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().create(viewer, body).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/clone/preview", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingCreateView.ClonePreview>> previewListingClone(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                    @RequestBody ListingCreateView.CloneBody body) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().preview(viewer, body).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/clone", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingCreateView.Made>> cloneListings(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                      @RequestBody ListingCreateView.CloneBody body) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().clone(viewer, body).orElseThrow(support::missing), request);
    }

    private ListingCreateScreen screen() {
        ListingCreateScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
