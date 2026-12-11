package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.search.ListingSearch;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /app-api/search} (ADR-094): the listings of the quick search of the frame. Without the workspace it answers 404; a project the person does not see
 * is a 404 too. Internal like the rest of {@code /app-api}.
 */
@RestController
@AppNavEnabled
class AppApiSearchController {

    @Schema(name = "SearchResult")
    record Result(List<ListingSearch.Hit> hits) {
    }

    private final AppApiSupport support;
    private final ObjectProvider<ListingSearch> searches;

    AppApiSearchController(AppApiSupport support, ObjectProvider<ListingSearch> searches) {
        this.support = support;
        this.searches = searches;
    }

    @GetMapping(path = "/app-api/search", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Result>> search(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                               @RequestParam(name = "q", defaultValue = "") String query,
                                               @RequestParam(required = false) String project) {
        ListingSearch search = searches.getIfAvailable();
        if (search == null) {
            throw support.missing();
        }
        List<ListingSearch.Hit> hits = search.find(support.viewer(user, request).actor(), project, query).orElseThrow(support::missing);
        return support.ok(new Result(hits), request);
    }
}
