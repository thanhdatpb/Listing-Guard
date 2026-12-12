package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingEditScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What a person does on the page of a listing or a set that writes or tests (ADR-094, step 7b): {@code POST /app-api/listings/{id}/save}, {@code /check} and
 * {@code /marketplace}. A result a person can act on (a conflict, a refused value, too many tests) is in the answer; a listing they may not see is a 404 and one
 * they may not change a 403. Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingEditController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingEditScreen> screens;

    AppApiListingEditController(AppApiSupport support, ObjectProvider<ListingEditScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @PostMapping(path = "/{id}/save", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Saved>> saveListing(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id,
                                                                   @RequestBody ListingPageView.Edit edit) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().save(viewer, id, edit).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/check", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Checked>> checkListing(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id,
                                                                      @RequestBody ListingPageView.Edit edit) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().check(viewer, id, edit).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/marketplace", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Saved>> saveListingMarketplace(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                              @PathVariable UUID id, @RequestBody ListingPageView.MarketplaceEdit edit) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().saveMarketplace(viewer, id, edit).orElseThrow(support::missing), request);
    }

    private ListingEditScreen screen() {
        ListingEditScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
