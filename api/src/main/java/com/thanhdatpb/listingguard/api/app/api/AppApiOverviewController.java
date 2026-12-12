package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.overview.OverviewScreen;
import com.thanhdatpb.listingguard.api.app.overview.OverviewViews;
import com.thanhdatpb.listingguard.api.app.overview.ReportScreen;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import java.nio.charset.StandardCharsets;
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
    private final ReportScreen reports;

    AppApiOverviewController(AppApiSupport support, ObjectProvider<OverviewScreen> screens, ReportScreen reports) {
        this.support = support;
        this.screens = screens;
        this.reports = reports;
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

    /** The health report and the statistics of the verdicts for a period (ADR-018, ADR-034). A period that cannot be used is an {@code error} in the answer. */
    @GetMapping(path = "/report", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<OverviewViews.Report>> overviewReport(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                     @RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                                                     @RequestParam(required = false) String marketplace) {
        if (!reports.enabled()) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(reports.read(viewer, from, to, marketplace).orElseThrow(support::missing), request);
    }

    /** The verdicts of the reviewers on the findings for the same period: a request of its own, so that no request carries the whole report. */
    @GetMapping(path = "/report/verdicts", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<OverviewViews.Report>> overviewVerdicts(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                       @RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                                                       @RequestParam(required = false) String marketplace) {
        if (!reports.enabled()) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(reports.readVerdicts(viewer, from, to, marketplace).orElseThrow(support::missing), request);
    }

    /** The same verdicts as a CSV file, for a report to a manager. A refused period is a 400 with the reason as text. */
    @GetMapping(path = "/report.csv")
    ResponseEntity<byte[]> overviewReportCsv(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                             @RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                             @RequestParam(required = false) String marketplace) {
        if (!reports.enabled()) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        ReportScreen.Download file = reports.csv(viewer, from, to, marketplace).orElseThrow(support::missing);
        if (!file.ok()) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).contentType(new MediaType("text", "plain", StandardCharsets.UTF_8)).body(file.body());
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.name()).build().toString()).body(file.body());
    }
}
