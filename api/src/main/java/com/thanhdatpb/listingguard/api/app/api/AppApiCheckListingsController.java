package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckScreen.Refusal;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Applied;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Context;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.ExportRequest;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.FixAll;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.FixAllRequest;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.FixRequest;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Preview;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.ReportRequest;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Reported;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Sample;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Scan;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException;
import com.thanhdatpb.listingguard.api.plan.QuotaExceededException;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
import com.thanhdatpb.listingguard.api.web.Problems;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** JSON API for Quick Check's listing tab (ADR-087). */
@RestController
@RequestMapping("/app-api/check/listings")
@AppNavEnabled
class AppApiCheckListingsController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingCheckScreen> screens;

    AppApiCheckListingsController(AppApiSupport support, ObjectProvider<ListingCheckScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Context>> context(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        Viewer viewer = support.viewer(user, request);
        ListingCheckScreen screen = screen();
        return support.ok(refusing(() -> screen.context(viewer)), request);
    }

    @GetMapping(path = "/sample", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Sample>> sample(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        Viewer viewer = viewer(user, request);
        ListingCheckScreen screen = screen();
        return support.ok(refusing(() -> screen.sample(viewer)), request);
    }

    @PostMapping(path = "/scan", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Scan>> scan(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                           @RequestBody ScanRequest body) {
        ListingCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.scan(viewer, request.getSession().getId(), body.data(),
                body.marketplace(), body.productType(), body.mapping())), request);
    }

    @PostMapping(path = "/mapping", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingCheckView.MappingStep>> mapping(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                      @RequestBody MappingRequest body) {
        ListingCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.mapping(viewer, body.data(), body.marketplace(), body.mapping())), request);
    }

    @PostMapping(path = "/rewrite", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<java.util.List<ListingCheckView.Fix>>> rewrite(@AuthenticationPrincipal ConsoleUser user,
            HttpServletRequest request, @RequestBody ListingCheckView.RewriteRequest body) {
        ListingCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.rewrite(viewer, request.getSession().getId(), body.id(), body.row())), request);
    }

    @PostMapping(path = "/preview-fix", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Preview>> preview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                  @RequestBody FixRequest body) {
        ListingCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.preview(viewer, request.getSession().getId(), body.id(), body.row(),
                body.fixCode())), request);
    }

    @PostMapping(path = "/apply-fix", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Applied>> apply(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                @RequestBody FixRequest body) {
        ListingCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.apply(viewer, request.getSession().getId(), body.id(), body.row(),
                body.fixCode())), request);
    }

    @PostMapping(path = "/fix-all-certain", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<FixAll>> fixAll(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                @RequestBody FixAllRequest body) {
        ListingCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.fixAll(viewer, request.getSession().getId(), body.data(),
                body.marketplace(), body.productType(), body.mapping())), request);
    }

    @PostMapping(path = "/export", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> export(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                  @RequestBody ExportRequest body, @RequestParam String format, @RequestParam String part) {
        ListingCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        String text = refusing(() -> screen.export(viewer, request.getSession().getId(), body.id(), format, part)
                .orElseThrow(() -> problem(HttpStatus.GONE, "expired")));
        boolean csv = "csv".equalsIgnoreCase(format);
        byte[] bytes = ((csv ? "﻿" : "") + text).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(csv ? "text/csv;charset=UTF-8" : "text/tab-separated-values;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("listing-" + part.toLowerCase() + "." + format.toLowerCase()).build()
                                .toString())
                .body(bytes);
    }

    @PostMapping(path = "/{id}/report", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Reported>> report(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                  @PathVariable UUID id, @RequestBody ReportRequest body) {
        ListingCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.report(viewer, request.getSession().getId(), id, body.position(),
                body.reason())), request);
    }

    private Viewer viewer(ConsoleUser user, HttpServletRequest request) {
        return support.viewer(user, request);
    }

    private ListingCheckScreen screen() {
        ListingCheckScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }

    private static ErrorResponseException problem(HttpStatus status, String code) {
        return new ErrorResponseException(status, Problems.of(status, code, "The listing check was not done: " + code + "."), null);
    }

    private static <T> T refusing(Supplier<T> action) {
        try {
            return action.get();
        } catch (Refusal e) {
            throw problem(HttpStatus.valueOf(e.status()), e.code());
        } catch (com.thanhdatpb.listingguard.api.console.bulk.RowCheckService.Refusal e) {
            throw problem(HttpStatus.valueOf(e.status()), e.code());
        } catch (QuotaExceededException e) {
            throw problem(HttpStatus.TOO_MANY_REQUESTS, "quota");
        } catch (PlanNotAllowedException e) {
            throw problem(HttpStatus.FORBIDDEN, "plan");
        } catch (TrademarkUnavailableException e) {
            throw problem(HttpStatus.SERVICE_UNAVAILABLE, "trademark-not-configured");
        }
    }

    @Schema(name = "QuickCheckListingScanRequest")
    record ScanRequest(String marketplace, String productType, String data, java.util.Map<String, String> mapping) {
    }

    @Schema(name = "QuickCheckListingMappingRequest")
    record MappingRequest(String marketplace, String data, java.util.Map<String, String> mapping) {
    }
}
