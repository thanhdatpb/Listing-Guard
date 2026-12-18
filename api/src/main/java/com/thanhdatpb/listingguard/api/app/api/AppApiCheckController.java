package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckScreen;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckScreen.Refusal;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningException;
import com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException;
import com.thanhdatpb.listingguard.api.plan.QuotaExceededException;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
import com.thanhdatpb.listingguard.api.web.Problems;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.List;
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

/**
 * The keyword check of "Kiểm nhanh" (ADR-086) on {@code /app-api/check/keywords}: the form's context, the run, the sheets of an answer and the "Báo nhầm" of a
 * finding. Internal like the rest of {@code /app-api}; the check itself is the phrase screening the Console already runs. With the flag of the screen off every
 * address answers 404; with the phrase screening off the context says {@code DISABLED} so the screen can say why.
 */
@RestController
@RequestMapping("/app-api/check/keywords")
@AppNavEnabled
class AppApiCheckController {

    @Schema(name = "KeywordRunRequest")
    record RunRequest(String data, String marketplace, String productType, Integer phraseColumn, Integer volumeColumn) {
    }

    @Schema(name = "KeywordColumnsRequest")
    record ColumnsRequest(String data) {
    }

    @Schema(name = "KeywordReportRequest")
    record ReportRequest(int position, String reason) {
    }

    private final AppApiSupport support;
    private final ObjectProvider<KeywordCheckScreen> screens;

    AppApiCheckController(AppApiSupport support, ObjectProvider<KeywordCheckScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    private KeywordCheckScreen screen() {
        KeywordCheckScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<KeywordCheckView.Context>> context(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        Viewer viewer = support.viewer(user, request);
        KeywordCheckScreen screen = screens.getIfAvailable();
        return support.ok(screen == null ? new KeywordCheckView.Context("DISABLED", 0, List.of(), "", List.of(), "", "/app-api/check/keywords")
                : screen.context(viewer), request);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<KeywordCheckView.Result>> run(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestBody RunRequest body) {
        KeywordCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.run(viewer, request.getSession().getId(), body.data(), body.marketplace(), body.productType(),
                body.phraseColumn(), body.volumeColumn())), request);
    }

    @PostMapping(path = "/columns", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<KeywordCheckView.Columns>> columns(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestBody ColumnsRequest body) {
        KeywordCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.columns(viewer, body.data()), request);
    }

    @GetMapping("/{id}/sheet")
    ResponseEntity<byte[]> sheet(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id,
                                 @RequestParam(defaultValue = "tsv") String format, @RequestParam(defaultValue = "ALL") String group) {
        boolean csv = "csv".equalsIgnoreCase(format);
        if (!csv && !"tsv".equalsIgnoreCase(format)) {
            throw support.bad("The format is tsv or csv.");
        }
        KeywordCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        String text = screen.sheet(viewer, request.getSession().getId(), id, group, csv)
                .orElseThrow(() -> problem(HttpStatus.GONE, "expired"));
        // a byte order mark lets a spreadsheet read the accents of a downloaded file
        byte[] body = ((csv ? "﻿" : "") + text).getBytes(StandardCharsets.UTF_8);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(csv ? "text/csv;charset=UTF-8" : "text/tab-separated-values;charset=UTF-8"));
        if (csv) {
            response.header(HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename("keywords-" + group.toLowerCase() + ".csv").build().toString());
        }
        return response.body(body);
    }

    @PostMapping(path = "/{id}/report", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<KeywordCheckView.Reported>> report(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id,
                                                                  @RequestBody ReportRequest body) {
        KeywordCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.report(viewer, request.getSession().getId(), id, body.position(), body.reason())), request);
    }

    @GetMapping(path = "/{id}/phrase/{row}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<KeywordCheckView.Detail>> phrase(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id,
                                                                @PathVariable int row) {
        KeywordCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.detail(viewer, request.getSession().getId(), id, row)), request);
    }

    @GetMapping(path = "/history", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<KeywordCheckView.PastPage>> past(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                @RequestParam(required = false) String q, @RequestParam(defaultValue = "1") int page) {
        KeywordCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(refusing(() -> screen.past(viewer, q, page)), request);
    }

    private static ErrorResponseException problem(HttpStatus status, String code) {
        return new ErrorResponseException(status, Problems.of(status, code, "The check was not done: " + code + "."), null);
    }

    /** What the check refuses, as a problem with a stable code the screen has a sentence for. */
    private static <T> T refusing(Supplier<T> action) {
        try {
            return action.get();
        } catch (Refusal e) {
            throw problem(HttpStatus.valueOf(e.status()), e.code());
        } catch (PhraseScreeningException e) {
            throw problem(e.status(), e.code());
        } catch (TrademarkUnavailableException e) {
            throw problem(HttpStatus.SERVICE_UNAVAILABLE, "trademark-not-configured");
        } catch (QuotaExceededException e) {
            throw problem(HttpStatus.TOO_MANY_REQUESTS, "quota");
        } catch (PlanNotAllowedException e) {
            throw problem(HttpStatus.FORBIDDEN, "plan");
        }
    }
}
