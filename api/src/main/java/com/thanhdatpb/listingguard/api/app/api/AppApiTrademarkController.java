package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkScreen;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertActions.AlertException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /app-api/trademark} (ADR-086): the alerts of the trademark by mark, in four tabs, as one view model; their text form for a Sheet; the request of
 * "Báo nhầm" and the switch of the e-mail of 08:00. Internal like the rest of {@code /app-api}. With the flag of the screen off, or without the alerts by project
 * (ADR-077), every address answers 404, as a page that was never there.
 */
@RestController
@RequestMapping("/app-api/trademark")
@AppNavEnabled
class AppApiTrademarkController {

    private static final String EXPORT_FILE = "trademark-marks.csv";

    @Schema(name = "TrademarkReportRequest")
    record ReportRequest(List<UUID> ids, String reason) {
    }

    @Schema(name = "TrademarkEmailRequest")
    record EmailRequest(boolean enabled) {
    }

    @org.springframework.beans.factory.annotation.Value("${listing-guard.app.trademark.enabled:false}")
    private boolean enabled;

    private final AppApiSupport support;
    private final ObjectProvider<TrademarkScreen> screens;

    AppApiTrademarkController(AppApiSupport support, ObjectProvider<TrademarkScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    private TrademarkScreen screen() {
        TrademarkScreen screen = screens.getIfAvailable();
        if (!enabled || screen == null) {
            throw support.missing();
        }
        return screen;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<TrademarkView.Data>> view(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                         @RequestParam(required = false) String project, @RequestParam(required = false) String tab, @RequestParam(required = false) String q) {
        TrademarkScreen screen = screen();
        if (q != null && q.length() > 120) {
            throw support.bad("The trademark search accepts up to 120 characters.");
        }
        return support.ok(screen.of(support.viewer(user, request), project, tab, q), request);
    }

    @GetMapping("/export")
    ResponseEntity<byte[]> export(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestParam(defaultValue = "tsv") String format,
                                  @RequestParam(required = false) String project, @RequestParam(required = false) String tab,
                                  @RequestParam(required = false) String mark) {
        boolean csv = "csv".equalsIgnoreCase(format);
        if (!csv && !"tsv".equalsIgnoreCase(format)) {
            throw support.bad("The format is tsv or csv.");
        }
        TrademarkScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        // a byte order mark lets a spreadsheet read the accents of a downloaded file
        byte[] body = ((csv ? "﻿" : "") + screen.sheet(viewer, project, tab, mark, csv)).getBytes(StandardCharsets.UTF_8);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(csv ? "text/csv;charset=UTF-8" : "text/tab-separated-values;charset=UTF-8"));
        if (csv) {
            response.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(EXPORT_FILE).build().toString());
        }
        return response.body(body);
    }

    @PostMapping(path = "/report", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<TrademarkView.ReportResult>> report(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                   @RequestBody ReportRequest body) {
        TrademarkScreen screen = screen();
        try {
            return support.ok(screen.report(support.viewer(user, request), body.ids(), body.reason()), request);
        } catch (AlertException e) {
            HttpStatus status = switch (e.code()) {
                case "not-found" -> HttpStatus.NOT_FOUND;
                case "forbidden" -> HttpStatus.FORBIDDEN;
                case "closed", "waiting" -> HttpStatus.CONFLICT;
                default -> HttpStatus.BAD_REQUEST;
            };
            throw new ErrorResponseException(status, Problems.of(status, e.code(), "The request was not taken: " + e.code() + "."), null);
        }
    }

    /** Asks the USPTO again about the filing of a mark on the screen (ADR-113). */
    @PostMapping(path = "/uspto-check", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<UsptoCheckView.Answer>> checkTrademarkAtUspto(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                             @RequestBody UsptoCheckView.Request body) {
        TrademarkScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.askUspto(viewer, body.serial()).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/email", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<EmailRequest>> email(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestBody EmailRequest body) {
        TrademarkScreen screen = screen();
        screen.email(support.viewer(user, request), body.enabled());
        return support.ok(body, request);
    }
}
