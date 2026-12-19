package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.feed.FeedReportService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/app-api/feed-reports")
@AppNavEnabled
class AppApiFeedReportController {
    record AccountOption(String id, String name) { }
    private final AppApiSupport support;
    private final ObjectProvider<FeedReportService> reports;
    private final ObjectProvider<WorkspaceAccess> access;

    private final ConsoleMessages messages;

    AppApiFeedReportController(AppApiSupport support, ObjectProvider<FeedReportService> reports, ObjectProvider<WorkspaceAccess> access,
                               ConsoleMessages messages) {
        this.messages = messages;
        this.support = support;
        this.reports = reports;
        this.access = access;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<List<AccountOption>>> accounts(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        FeedReportService service = service();
        var actor = support.viewer(user, request).actor();
        List<AccountOption> options = access.getObject().accounts(actor).stream()
                .filter(a -> a.enabled() && a.marketplace() == Marketplace.AMAZON)
                .filter(a -> access.getObject().can(actor, Operation.EXPORT, a.id(), actor.accountId()))
                .map(a -> new AccountOption(a.id().toString(), a.name())).toList();
        return support.ok(options, request);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<FeedReportService.Result>> upload(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                   @RequestParam UUID account, @RequestParam MultipartFile file,
                                                                   @RequestParam(required = false) String encoding,
                                                                   @RequestParam(required = false) Long export) throws IOException {
        FeedReportService service = service();
        try {
            return support.ok(service.upload(support.viewer(user, request).actor(), account, file.getOriginalFilename(), file.getBytes(),
                    encoding == null || encoding.isBlank() ? null : TextEncoding.parse(encoding).orElseThrow(() -> new IllegalArgumentException("Encoding không hỗ trợ")), export), request);
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw support.forbidden("Không có quyền tải report cho tài khoản này");
            }
            throw e;
        } catch (IllegalArgumentException | SheetRejected e) {
            throw new ErrorResponseException(HttpStatus.UNPROCESSABLE_ENTITY,
                    Problems.of(HttpStatus.UNPROCESSABLE_ENTITY, "feed-report-unreadable", e.getMessage()), null);
        }
    }

    @GetMapping(path = "/exports", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<List<FeedReportService.ExportChoice>>> exports(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                 @RequestParam UUID account) {
        try {
            return support.ok(service().exports(support.viewer(user, request).actor(), account,
                    at -> ConsoleDates.dateTime(messages, at)), request);
        } catch (IllegalArgumentException e) {
            throw support.missing();
        }
    }

    @GetMapping(path = "/history", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<List<FeedReportService.Summary>>> history(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                           @RequestParam UUID account) {
        try {
            return support.ok(service().history(support.viewer(user, request).actor(), account,
                    at -> ConsoleDates.dateTime(messages, at)), request);
        } catch (IllegalArgumentException e) {
            throw support.missing();
        }
    }

    @GetMapping(path = "/listings/{listingId}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<List<FeedReportService.Item>>> listing(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                        @PathVariable UUID listingId) {
        try {
            return support.ok(service().latestForListing(support.viewer(user, request).actor(), listingId), request);
        } catch (IllegalArgumentException e) {
            throw support.missing();
        }
    }

    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<FeedReportService.Result>> result(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                   @PathVariable long id) {
        try {
            return support.ok(service().result(support.viewer(user, request).actor(), id), request);
        } catch (IllegalArgumentException e) {
            throw support.missing();
        }
    }

    private FeedReportService service() {
        FeedReportService service = reports.getIfAvailable();
        if (service == null) throw support.missing();
        return service;
    }
}
