package com.thanhdatpb.listingguard.api.trademark.intelligence;

import static com.thanhdatpb.listingguard.api.docs.ApiExamples.DATA_VERSIONS_RESULT;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.MARK_LOOKUP_FOUND;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.MARK_SCREEN_REQUEST;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.MARK_SCREEN_RESULT;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_INVALID_REQUEST;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_PLAN_NOT_ALLOWED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_QUOTA_EXCEEDED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_RATE_LIMITED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_TOO_LARGE;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_TRADEMARK_NOT_CONFIGURED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_UNAUTHORIZED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_UNKNOWN_PRODUCT_TYPE;

import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.security.ApiKeyFilter;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.DataVersionsResult;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.MarkLookupResult;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.MarkScreenRequest;
import com.thanhdatpb.listingguard.api.trademark.intelligence.MarkIntelligenceModels.MarkScreenResult;
import com.thanhdatpb.listingguard.api.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only mark intelligence endpoints (ADR-093 section 5): {@code GET /api/v1/marks/lookup},
 * {@code POST /api/v1/marks/screen}, and {@code GET /api/v1/data-versions}.
 */
@RestController
@Tag(name = "Mark intelligence", description = "Read-only trademark intelligence: lookup, phrase screening, and data versions.")
public class MarkIntelligenceController {

    private static final String PROBLEM = "application/problem+json";

    private final MarkIntelligenceService service;

    public MarkIntelligenceController(MarkIntelligenceService service) {
        this.service = service;
    }

    @GetMapping(value = "/api/v1/marks/lookup", produces = "application/json")
    @Operation(
            operationId = "lookupMark",
            summary = "Look up mark intelligence for one normalized mark text",
            description = """
                    Returns offline distinctiveness statistics, Wikidata CC0 famous-entity matches, capped and paged
                    live USPTO serials, owners, Nice classes, disclaimer flag, and USPTO TSDR look-up links.
                    Requires X-API-Key, applies rate limiting and client-scoped quota units, and never stores or logs
                    the submitted mark text.""",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Mark intelligence for the normalized mark text.",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = MarkLookupResult.class),
                                    examples = @ExampleObject(name = "found", value = MARK_LOOKUP_FOUND))),
                    @ApiResponse(responseCode = "400", description = "Invalid parameters (blank text, invalid Nice class, or out-of-range page/size).",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_INVALID_REQUEST))),
                    @ApiResponse(responseCode = "401", description = "Missing or invalid API key.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_UNAUTHORIZED))),
                    @ApiResponse(responseCode = "403", description = "The client's plan does not include the trademark-risk pack.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_PLAN_NOT_ALLOWED))),
                    @ApiResponse(responseCode = "429", description = "Client rate limit or monthly quota exceeded.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = {
                                            @ExampleObject(name = "rate-limited", value = PROBLEM_RATE_LIMITED),
                                            @ExampleObject(name = "quota-exceeded", value = PROBLEM_QUOTA_EXCEEDED)})),
                    @ApiResponse(responseCode = "503", description = "No trademark catalog is served.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_TRADEMARK_NOT_CONFIGURED)))
            })
    public MarkLookupResult lookup(
            @Parameter(hidden = true) @RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) AuthenticatedClient client,
            @Parameter(description = "Mark text to normalize and look up.", example = "Zorvex", required = true)
            @RequestParam String text,
            @Parameter(description = "Optional Nice class filter (1-45).")
            @RequestParam(required = false) List<Integer> classes,
            @Parameter(description = "Zero-based page index.", example = "0")
            @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size (default 20, max 100).", example = "20")
            @RequestParam(required = false) Integer size) {
        return service.lookup(client, text, classes, page, size);
    }

    @PostMapping(value = "/api/v1/marks/screen", consumes = "application/json", produces = "application/json")
    @Operation(
            operationId = "screenMarks",
            summary = "Screen short phrases against the served catalog and risk scorer",
            description = """
                    Screens up to the configured maximum of short phrases (default 25), returning per-phrase candidates,
                    shadow risk score, proposed level, reasons, and data versions. Built on phrase screening (ADR-055);
                    never stores or logs submitted phrases.""",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = MarkScreenRequest.class),
                            examples = @ExampleObject(name = "screen-phrases", value = MARK_SCREEN_REQUEST))),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Per-phrase screening candidates and shadow risk scores.",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = MarkScreenResult.class),
                                    examples = @ExampleObject(name = "screen-result", value = MARK_SCREEN_RESULT))),
                    @ApiResponse(responseCode = "400", description = "Invalid request, too many phrases, unknown marketplace, or unknown product_type.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = {
                                            @ExampleObject(name = "invalid-request", value = PROBLEM_INVALID_REQUEST),
                                            @ExampleObject(name = "unknown-product-type", value = PROBLEM_UNKNOWN_PRODUCT_TYPE)})),
                    @ApiResponse(responseCode = "401", description = "Missing or invalid API key.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_UNAUTHORIZED))),
                    @ApiResponse(responseCode = "403", description = "The client's plan does not include the trademark-risk pack.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_PLAN_NOT_ALLOWED))),
                    @ApiResponse(responseCode = "413", description = "Request body over the size limit (256 KB).",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_TOO_LARGE))),
                    @ApiResponse(responseCode = "415", description = "Request body is not application/json.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class))),
                    @ApiResponse(responseCode = "422", description = "Marketplace is planned but not supported yet.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class))),
                    @ApiResponse(responseCode = "429", description = "Client rate limit or monthly quota exceeded.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = {
                                            @ExampleObject(name = "rate-limited", value = PROBLEM_RATE_LIMITED),
                                            @ExampleObject(name = "quota-exceeded", value = PROBLEM_QUOTA_EXCEEDED)})),
                    @ApiResponse(responseCode = "503", description = "No trademark catalog is served and the client has no enabled watchlist.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_TRADEMARK_NOT_CONFIGURED)))
            })
    public MarkScreenResult screen(
            @Parameter(hidden = true) @RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) AuthenticatedClient client,
            @Valid @RequestBody MarkScreenRequest request) {
        return service.screen(client, request);
    }

    @GetMapping(value = "/api/v1/data-versions", produces = "application/json")
    @Operation(
            operationId = "getDataVersions",
            summary = "Get active catalog, data bundle and scorer versions",
            description = """
                    Returns the active served trademark catalog, enriched data bundle (V86/V87), and risk scorer
                    versions with dates and upstream sources. Requires X-API-Key and is rate limited; costs no quota.""",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Active data versions.",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = DataVersionsResult.class),
                                    examples = @ExampleObject(name = "versions", value = DATA_VERSIONS_RESULT))),
                    @ApiResponse(responseCode = "401", description = "Missing or invalid API key.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_UNAUTHORIZED))),
                    @ApiResponse(responseCode = "429", description = "Client rate limit exceeded.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_RATE_LIMITED)))
            })
    public DataVersionsResult dataVersions() {
        return service.dataVersions();
    }

    @ExceptionHandler(MarkIntelligenceException.class)
    public ProblemDetail problem(MarkIntelligenceException exception) {
        ProblemDetail detail = Problems.of(exception.status(), exception.code(), exception.getMessage());
        exception.properties().forEach(detail::setProperty);
        return detail;
    }
}
