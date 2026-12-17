package com.thanhdatpb.listingguard.api.check;

import static com.thanhdatpb.listingguard.api.docs.ApiExamples.AMAZON_REQUEST;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.AMAZON_RESULT;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.ETSY_REQUEST;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.ETSY_RESULT;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.ETSY_RESULT_CACHED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_INVALID_REQUEST;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_NOT_FOUND;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_NOT_YET_SUPPORTED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_PLAN_NOT_ALLOWED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_QUOTA_EXCEEDED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_RATE_LIMITED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_TOO_LARGE;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_UNAUTHORIZED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_UNKNOWN_MARKETPLACE;

import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.security.ApiKeyFilter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/checks")
@Tag(name = "Checks", description = "Check a listing and read stored results.")
public class CheckController {

    private static final String PROBLEM = "application/problem+json";

    private final CheckService service;
    private final FixesProperties fixes;
    private final ObjectMapper objectMapper;
    private final com.thanhdatpb.listingguard.api.history.CheckHistoryRecorder history;

    public CheckController(CheckService service, FixesProperties fixes, ObjectMapper objectMapper,
                           com.thanhdatpb.listingguard.api.history.CheckHistoryRecorder history) {
        this.service = service;
        this.fixes = fixes;
        this.objectMapper = objectMapper;
        this.history = history;
    }

    @PostMapping
    @Operation(
            summary = "Check a listing",
            description = """
                    Normalizes the listing, runs the marketplace's rules and stores the result. If the same listing content \
                    was already checked by the calling client with the same analysisVersion, the stored result is returned \
                    instead and `cached` is true (no new check is created); results are never shared between clients. A new result counts one unit of the client's monthly quota where plans are on (see `GET /api/v1/usage`); a cached one costs nothing. The listing is the marketplace's own format; for Etsy it is the \
                    Open API v3 style JSON with snake_case fields, for Amazon the simple format with title, brand, \
                    bullet_points, description, search_terms, product_type, price, quantity and images.""",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = CheckRequest.class),
                            examples = {
                                    @ExampleObject(name = "etsy-listing", summary = "An Etsy listing with problems",
                                            value = ETSY_REQUEST),
                                    @ExampleObject(name = "amazon-listing", summary = "An Amazon listing with problems",
                                            value = AMAZON_REQUEST)})),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The check result.",
                            content = @Content(mediaType = "application/json", schema = @Schema(implementation = CheckResult.class),
                                    examples = {
                                            @ExampleObject(name = "findings", summary = "A fresh Etsy check with findings", value = ETSY_RESULT),
                                            @ExampleObject(name = "amazon-findings", summary = "A fresh Amazon check with findings", value = AMAZON_RESULT),
                                            @ExampleObject(name = "cached", summary = "The same listing again: stored result", value = ETSY_RESULT_CACHED)})),
                    @ApiResponse(responseCode = "400", description = "Invalid request (code `invalid-request`) or unknown marketplace (`unknown-marketplace`).",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class), examples = {
                                    @ExampleObject(name = "invalid-request", value = PROBLEM_INVALID_REQUEST),
                                    @ExampleObject(name = "unknown-marketplace", value = PROBLEM_UNKNOWN_MARKETPLACE)})),
                    @ApiResponse(responseCode = "401", description = "Missing or invalid API key.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_UNAUTHORIZED))),
                    @ApiResponse(responseCode = "403", description = "The client's plan does not include this pack (code `plan-not-allowed`; only where plans are on). Retrying does not help.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_PLAN_NOT_ALLOWED))),
                    @ApiResponse(responseCode = "413", description = "The request body is over the size limit (256 KB).",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_TOO_LARGE))),
                    @ApiResponse(responseCode = "415", description = "The body is not application/json (code `unsupported-media-type`).",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class))),
                    @ApiResponse(responseCode = "422", description = "The marketplace is planned but not supported yet (code `marketplace-not-yet-supported`). No marketplace is planned today.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_NOT_YET_SUPPORTED))),
                    @ApiResponse(responseCode = "429", description = "Two different answers, told apart by `code`. `rate-limited`: too many requests for the calling client; retry after the Retry-After header. `quota-exceeded` (only where plans are on): the month's quota of the client's plan is used up; there is no Retry-After, and retrying before `resetAt` does not help. A result already stored is still answered.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = {
                                            @ExampleObject(name = "rate-limited", value = PROBLEM_RATE_LIMITED),
                                            @ExampleObject(name = "quota-exceeded", value = PROBLEM_QUOTA_EXCEEDED)}))})
    public ResponseEntity<String> check(@Parameter(hidden = true) @RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) AuthenticatedClient client,
                                     @Valid @RequestBody CheckRequest request) {
        CheckResult result = service.check(client.id(), request);
        history.api(client, com.thanhdatpb.listingguard.api.plan.Pack.LISTING_RULES.id(), result.checkId(), result.marketplace(), 1, null);
        return response(result);
    }

    @GetMapping("/{id}")
    @Operation(
            summary = "Read a stored check",
            description = "Returns the stored result of an earlier check of the calling client, in the same shape as the POST response (`cached` is false).",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The stored check result.",
                            content = @Content(mediaType = "application/json", schema = @Schema(implementation = CheckResult.class),
                                    examples = @ExampleObject(value = ETSY_RESULT))),
                    @ApiResponse(responseCode = "400", description = "The id is not a UUID.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class))),
                    @ApiResponse(responseCode = "401", description = "Missing or invalid API key.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_UNAUTHORIZED))),
                    @ApiResponse(responseCode = "404", description = "No check with this id for the calling client (code `check-not-found`). A check of another client gives the same answer.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_NOT_FOUND))),
                    @ApiResponse(responseCode = "429", description = "Rate limit exceeded for the calling client.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_RATE_LIMITED)))})
    public ResponseEntity<String> get(@Parameter(hidden = true) @RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) AuthenticatedClient client,
                                   @Parameter(description = "checkId returned by POST /api/v1/checks") @PathVariable UUID id) {
        return response(service.get(client.id(), id));
    }

    private ResponseEntity<String> response(CheckResult result) {
        try {
            Class<?> view = fixes.enabled() ? CheckResult.DetailedView.class : CheckResult.LegacyView.class;
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.writerWithView(view).writeValueAsString(result));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize check result", e);
        }
    }
}
