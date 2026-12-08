package com.thanhdatpb.listingguard.api.web;

import com.thanhdatpb.listingguard.api.check.CheckNotFoundException;
import com.thanhdatpb.listingguard.api.check.MarketplaceNotYetSupportedException;
import com.thanhdatpb.listingguard.api.check.UnknownMarketplaceException;
import com.thanhdatpb.listingguard.api.console.bulk.RowCheckService;
import com.thanhdatpb.listingguard.api.feedback.FindingNotFoundException;
import com.thanhdatpb.listingguard.api.feedback.InvalidFeedbackException;
import com.thanhdatpb.listingguard.api.image.ImageCheckNotFoundException;
import com.thanhdatpb.listingguard.api.image.ImageChecksUnavailableException;
import com.thanhdatpb.listingguard.api.image.TooManyImagesException;
import com.thanhdatpb.listingguard.api.image.UnknownImageProfileException;
import com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException;
import com.thanhdatpb.listingguard.api.plan.QuotaExceededException;
import com.thanhdatpb.listingguard.api.policy.CorpusModelMismatchException;
import com.thanhdatpb.listingguard.api.report.InvalidReportPeriodException;
import com.thanhdatpb.listingguard.api.report.ReportPeriodTooLongException;
import com.thanhdatpb.listingguard.api.ruleset.RulesetNotFoundException;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckNotFoundException;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.api.personalization.PersonalizationScreeningNotFoundException;
import com.thanhdatpb.listingguard.api.variation.VariationCheckNotFoundException;
import com.thanhdatpb.listingguard.personalization.config.UnknownPrintProfileException;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingException;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingNotConfiguredException;
import com.thanhdatpb.listingguard.trademark.config.UnknownProductTypeException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Turns every failure into an RFC 7807 problem with a stable {@code code} (see {@link Problems}). Spring's own
 * exceptions (bad JSON, wrong method, wrong media type, unknown route) are handled by the base class and get the
 * same shape.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** The HTML error page of the workspace console (ADR-075); absent without the console. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.console.ConsoleErrorPage> consoleError;

    @org.springframework.beans.factory.annotation.Autowired
    void setConsoleError(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.console.ConsoleErrorPage> consoleError) {
        this.consoleError = consoleError;
    }

    @ExceptionHandler(UnknownMarketplaceException.class)
    public ProblemDetail unknownMarketplace(UnknownMarketplaceException e) {
        return Problems.of(HttpStatus.BAD_REQUEST, "unknown-marketplace", e.getMessage());
    }

    /**
     * The row-check service refused a table (ADR-087, ADR-089): it cannot be read, holds no data row, or holds more
     * rows than the deployment allows. The refusal carries no listing text, so the detail is a fixed sentence.
     */
    @ExceptionHandler(RowCheckService.Refusal.class)
    public ProblemDetail refusedTable(RowCheckService.Refusal e) {
        if (e.status() == 413) {
            return Problems.of(HttpStatus.CONTENT_TOO_LARGE, "payload-too-large",
                    "The table is larger than the deployment allows.");
        }
        return Problems.of(HttpStatus.BAD_REQUEST, "invalid-request",
                "The table cannot be read, holds no data row, or holds more rows than the deployment allows.");
    }

    @ExceptionHandler(MarketplaceNotYetSupportedException.class)
    public ProblemDetail marketplaceNotYetSupported(MarketplaceNotYetSupportedException e) {
        return Problems.of(HttpStatus.UNPROCESSABLE_CONTENT, "marketplace-not-yet-supported", e.getMessage());
    }

    @ExceptionHandler(CheckNotFoundException.class)
    public ProblemDetail checkNotFound(CheckNotFoundException e) {
        return Problems.of(HttpStatus.NOT_FOUND, "check-not-found", e.getMessage());
    }

    /** No text ruleset is active for the marketplace of {@code GET /api/v1/rulesets/{marketplace}/limits}. */
    @ExceptionHandler(RulesetNotFoundException.class)
    public ProblemDetail rulesetNotFound(RulesetNotFoundException e) {
        return Problems.of(HttpStatus.NOT_FOUND, "ruleset-not-found", e.getMessage());
    }

    /** A trademark check of another client, an unknown one and an expired one all answer alike (ADR-007, ADR-009). */
    @ExceptionHandler(TrademarkCheckNotFoundException.class)
    public ProblemDetail trademarkCheckNotFound(TrademarkCheckNotFoundException e) {
        return Problems.of(HttpStatus.NOT_FOUND, "trademark-check-not-found", e.getMessage());
    }

    /** A variation check of another client, an unknown one and an expired one all answer alike (ADR-007, ADR-015). */
    @ExceptionHandler(VariationCheckNotFoundException.class)
    public ProblemDetail variationCheckNotFound(VariationCheckNotFoundException e) {
        return Problems.of(HttpStatus.NOT_FOUND, "variation-check-not-found", e.getMessage());
    }

    /** A screening of another client, an unknown one and an expired one all answer alike (ADR-007, ADR-016). */
    @ExceptionHandler(PersonalizationScreeningNotFoundException.class)
    public ProblemDetail personalizationScreeningNotFound(PersonalizationScreeningNotFoundException e) {
        return Problems.of(HttpStatus.NOT_FOUND, "personalization-screening-not-found", e.getMessage());
    }

    /**
     * The request named a print profile that the ruleset does not declare (ADR-016). It is never replaced by the default,
     * because the answer would then describe a printer the client did not name; the declared codes are in {@code known}.
     */
    @ExceptionHandler(UnknownPrintProfileException.class)
    public ProblemDetail unknownPrintProfile(UnknownPrintProfileException e) {
        ProblemDetail problem = Problems.of(HttpStatus.BAD_REQUEST, "unknown-print-profile", e.getMessage());
        problem.setProperty("known", e.known());
        return problem;
    }

    /** An image check of another client, an unknown one and an expired one all answer alike (ADR-007, ADR-008). */
    @ExceptionHandler(ImageCheckNotFoundException.class)
    public ProblemDetail imageCheckNotFound(ImageCheckNotFoundException e) {
        return Problems.of(HttpStatus.NOT_FOUND, "image-check-not-found", e.getMessage());
    }

    /** Image checks are switched off in this deployment; only that endpoint is affected (ADR-008). */
    @ExceptionHandler(ImageChecksUnavailableException.class)
    public ProblemDetail imageChecksNotConfigured(ImageChecksUnavailableException e) {
        return Problems.of(HttpStatus.SERVICE_UNAVAILABLE, "image-checks-not-configured", e.getMessage());
    }

    /** The request named an image profile the ruleset does not declare; it is never replaced by the default (ADR-008). */
    @ExceptionHandler(UnknownImageProfileException.class)
    public ProblemDetail unknownImageProfile(UnknownImageProfileException e) {
        ProblemDetail problem = Problems.of(HttpStatus.BAD_REQUEST, "unknown-image-profile", e.getMessage());
        problem.setProperty("known", e.known());
        return problem;
    }

    /**
     * The request named a {@code product_type} that the trademark ruleset does not declare (ADR-009). It is never ignored or
     * guessed, because the answer would then not be the one the client asked for; the declared keys are in {@code known}.
     */
    @ExceptionHandler(UnknownProductTypeException.class)
    public ProblemDetail unknownProductType(UnknownProductTypeException e) {
        ProblemDetail problem = Problems.of(HttpStatus.BAD_REQUEST, "unknown-product-type", e.getMessage());
        problem.setProperty("known", e.known());
        return problem;
    }

    /** More images than the deployment allows in one request; the limit and the count are in the members (ADR-008). */
    @ExceptionHandler(TooManyImagesException.class)
    public ProblemDetail tooManyImages(TooManyImagesException e) {
        ProblemDetail problem = Problems.of(HttpStatus.BAD_REQUEST, "too-many-images", e.getMessage());
        problem.setProperty("maxImages", e.maxImages());
        problem.setProperty("submitted", e.submitted());
        return problem;
    }

    /**
     * A multipart request the container could not read: not multipart after all, a broken boundary, too many parts. Never a
     * 500, and the parser's own message (which can quote the request) is not repeated. A request over the size limit is
     * {@link org.springframework.web.multipart.MaxUploadSizeExceededException}, handled by the base class as a 413.
     */
    @ExceptionHandler(MultipartException.class)
    public ProblemDetail invalidMultipart(MultipartException e) {
        log.debug("Unreadable multipart request: {}", e.getMessage());
        return Problems.of(HttpStatus.BAD_REQUEST, "invalid-request",
                "The multipart request could not be read: check the boundary and the number of parts.");
    }

    /** No trademark catalog is served (not configured, or refused); only trademark checks are affected, not /checks (ADR-009). */
    @ExceptionHandler(TrademarkUnavailableException.class)
    public ProblemDetail trademarkNotConfigured(TrademarkUnavailableException e) {
        return Problems.of(HttpStatus.SERVICE_UNAVAILABLE, "trademark-not-configured", e.getMessage());
    }

    /** A submitted watchlist has problems (ADR-031): every one is listed, with the path of its field; nothing was stored. */
    @ExceptionHandler(WatchlistService.InvalidWatchlistException.class)
    public ProblemDetail invalidWatchlist(WatchlistService.InvalidWatchlistException e) {
        ProblemDetail problem = Problems.of(HttpStatus.BAD_REQUEST, "invalid-request", e.getMessage());
        problem.setProperty("errors", e.problems().stream()
                .map(p -> Map.of("field", p.field(), "message", p.message())).toList());
        return problem;
    }

    /** The watchlist changed since the revision of {@code If-Match} (ADR-031); the current revision is in the answer. */
    @ExceptionHandler(WatchlistService.RevisionMismatchException.class)
    public ProblemDetail watchlistRevisionMismatch(WatchlistService.RevisionMismatchException e) {
        ProblemDetail problem = Problems.of(HttpStatus.PRECONDITION_FAILED, WatchlistService.RevisionMismatchException.CODE,
                e.getMessage());
        problem.setProperty("currentRevision", e.currentRevision());
        return problem;
    }

    /** The client's plan does not include the pack of the endpoint (ADR-013). Retrying does not help. */
    @ExceptionHandler(PlanNotAllowedException.class)
    public ProblemDetail planNotAllowed(PlanNotAllowedException e) {
        ProblemDetail problem = Problems.of(HttpStatus.FORBIDDEN, PlanNotAllowedException.CODE, e.getMessage());
        problem.setProperty("plan", e.plan());
        problem.setProperty("pack", e.pack().id());
        return problem;
    }

    /**
     * The monthly quota is used up (ADR-013). There is deliberately no {@code Retry-After}: it would tell a client that
     * retries 429 after that header to wait for days. {@code rate-limited}, which has one, is the retryable 429.
     */
    @ExceptionHandler(QuotaExceededException.class)
    public ProblemDetail quotaExceeded(QuotaExceededException e) {
        ProblemDetail problem = Problems.of(HttpStatus.TOO_MANY_REQUESTS, QuotaExceededException.CODE, e.getMessage());
        problem.setProperty("plan", e.plan());
        problem.setProperty("quota", e.quota());
        problem.setProperty("used", e.used());
        problem.setProperty("resetAt", e.resetAt().toString());
        return problem;
    }

    /** The period of a report is missing, malformed or reversed (ADR-018). */
    @ExceptionHandler(InvalidReportPeriodException.class)
    public ProblemDetail invalidReportPeriod(InvalidReportPeriodException e) {
        return Problems.of(HttpStatus.BAD_REQUEST, InvalidReportPeriodException.CODE, e.getMessage());
    }

    /** A verdict whose pack, verdict or note cannot be stored; the message never repeats the note (ADR-034). */
    @ExceptionHandler(InvalidFeedbackException.class)
    public ProblemDetail invalidFeedback(InvalidFeedbackException e) {
        return Problems.of(HttpStatus.BAD_REQUEST, InvalidFeedbackException.CODE, e.getMessage());
    }

    /** No finding of the calling client at that address: unknown, another client's and expired answer alike (ADR-034). */
    @ExceptionHandler(FindingNotFoundException.class)
    public ProblemDetail findingNotFound(FindingNotFoundException e) {
        return Problems.of(HttpStatus.NOT_FOUND, FindingNotFoundException.CODE, e.getMessage());
    }

    /** The period of a report is longer than the deployment allows; the limit and the request are in the members (ADR-018). */
    @ExceptionHandler(ReportPeriodTooLongException.class)
    public ProblemDetail reportPeriodTooLong(ReportPeriodTooLongException e) {
        ProblemDetail problem = Problems.of(HttpStatus.BAD_REQUEST, ReportPeriodTooLongException.CODE, e.getMessage());
        problem.setProperty("maxDays", e.maxDays());
        problem.setProperty("requestedDays", e.requestedDays());
        return problem;
    }

    /** Input that a lower layer rejected, such as a listing that is not a JSON object. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail invalidInput(IllegalArgumentException e) {
        return Problems.of(HttpStatus.BAD_REQUEST, "invalid-request", e.getMessage());
    }

    /** No embedding provider is selected (the default); only what needs embeddings is affected, rule checks are not (ADR-012). */
    @ExceptionHandler(EmbeddingNotConfiguredException.class)
    public ProblemDetail embeddingNotConfigured(EmbeddingNotConfiguredException e) {
        return Problems.of(HttpStatus.SERVICE_UNAVAILABLE, "embedding-not-configured", e.getMessage());
    }

    /** The embedding backend (the embedding API or Ollama) is down or misconfigured; the message says what to check. */
    @ExceptionHandler(EmbeddingException.class)
    public ProblemDetail embeddingUnavailable(EmbeddingException e) {
        return Problems.of(HttpStatus.SERVICE_UNAVAILABLE, "embedding-unavailable", e.getMessage());
    }

    /** The stored corpus was embedded by another model; searching would return wrong results, so it is refused (ADR-012). */
    @ExceptionHandler(CorpusModelMismatchException.class)
    public ProblemDetail corpusModelMismatch(CorpusModelMismatchException e) {
        return Problems.of(HttpStatus.SERVICE_UNAVAILABLE, "corpus-model-mismatch", e.getMessage());
    }

    /** Anything unexpected: logged with its request id, answered without internal details. */
    @ExceptionHandler(Exception.class)
    public ProblemDetail unexpected(Exception e, HttpServletRequest request) {
        log.error("Unhandled exception for {} {}", request.getMethod(), request.getRequestURI(), e);
        return Problems.of(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error",
                "An unexpected error occurred. Quote the requestId when reporting it.");
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex, HttpHeaders headers,
                                                                  HttpStatusCode status, WebRequest request) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof PayloadTooLargeException) {
                ProblemDetail tooLarge = Problems.of(HttpStatus.CONTENT_TOO_LARGE, "payload-too-large", cause.getMessage() + ".");
                return handleExceptionInternal(ex, tooLarge, headers, HttpStatus.CONTENT_TOO_LARGE, request);
            }
        }
        ProblemDetail problem = Problems.of(status, "invalid-request", "The request body is missing or is not valid JSON.");
        return handleExceptionInternal(ex, problem, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex, HttpHeaders headers,
                                                                  HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = Problems.of(status, "invalid-request", "The request is not valid; see errors.");
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> Map.of("field", error.getField(), "message", String.valueOf(error.getDefaultMessage())))
                .toList();
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, status, request);
    }

    /** Gives every problem built by Spring itself the same {@code type}, {@code code} and {@code requestId}. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, status, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem) {
            if (ex instanceof NoResourceFoundException && request instanceof ServletWebRequest web) {
                problem.setDetail("No endpoint matches " + web.getRequest().getRequestURI());
            }
            Problems.decorate(problem, Problems.codeFor(status));
            var page = consoleError == null ? null : consoleError.getIfAvailable();
            if (page != null && request instanceof ServletWebRequest web && web.getResponse() != null) {
                Object requestId = problem.getProperties() == null ? null : problem.getProperties().get("requestId");
                return page.of(web.getRequest(), web.getResponse(), status, requestId).orElse(response);
            }
        }
        return response;
    }
}
