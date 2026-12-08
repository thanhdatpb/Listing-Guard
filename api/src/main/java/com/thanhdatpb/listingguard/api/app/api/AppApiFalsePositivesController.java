package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.feedback.FalsePositiveReviewService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /app-api/false-positives} (FP-1, ADR-088): the false positives of the client's own verdicts, counted by watchlist
 * entry, by rule and by catalog label, for the "Cần chỉnh" tab (UX-3). Only a LEAD of at least one project or a console ADMIN
 * reads it: the counts name the client's own rules and entries. Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/false-positives")
@AppNavEnabled
class AppApiFalsePositivesController {

    private final AppApiSupport support;
    private final FalsePositiveReviewService review;

    AppApiFalsePositivesController(AppApiSupport support, FalsePositiveReviewService review) {
        this.support = support;
        this.review = review;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<FalsePositiveReviewService.Review>> review(@AuthenticationPrincipal ConsoleUser user,
                                                                          HttpServletRequest request) {
        Viewer viewer = support.viewer(user, request);
        if (!viewer.admin() && !viewer.has(ProjectRole.LEAD)) {
            throw support.forbidden("Only a lead or an admin reads the false positives.");
        }
        return support.ok(review.review(viewer.clientId()), request);
    }
}
