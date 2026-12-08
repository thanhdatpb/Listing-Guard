package com.thanhdatpb.listingguard.api.sheet;

import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_INVALID_REQUEST;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_PLAN_NOT_ALLOWED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_QUOTA_EXCEEDED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_RATE_LIMITED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_TOO_LARGE;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_UNAUTHORIZED;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.PROBLEM_UNKNOWN_MARKETPLACE;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.SHEET_CHECK_REQUEST;
import static com.thanhdatpb.listingguard.api.docs.ApiExamples.SHEET_CHECK_RESULT;

import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.console.bulk.SheetCheckService;
import com.thanhdatpb.listingguard.api.security.ApiKeyFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Checks a table of listings for the Google Sheets add-on (ADR-089). The endpoint is served only where the Console is
 * on, because it calls the row-check service of the bulk check (ADR-087); where the Console is off the path is a 404,
 * as the bulk pages are. The answer is always in Vietnamese.
 */
@RestController
@RequestMapping("/api/v1/sheet-checks")
@Tag(name = "Sheet checks", description = "Check a table of listings, as sent by the Google Sheets add-on.")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class SheetCheckController {

    private static final String PROBLEM = "application/problem+json";

    private final SheetCheckService service;

    public SheetCheckController(SheetCheckService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(
            summary = "Check a table of listings",
            description = """
                    Checks up to 200 rows of a table, in the order sent, with the same checks, cache, plan packs and \
                    quota as the bulk check: a row that cannot be read costs no quota, a row already checked is answered \
                    from the cache, and a run that runs out of quota keeps the rows it already checked. Each row answers \
                    its level, a short Vietnamese summary and the findings with the column and passage they point at, so \
                    the caller can write the result next to the seller's own cells without touching them. The column of \
                    each header is guessed from its name, as in the bulk check; 'mapping' corrects a guess by header \
                    name. The scope defaults to 'content': only the fields the table has a column for are checked for \
                    presence, so a Sheet without a category, price or quantity column is not reported missing them.""",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = SheetCheckRequest.class),
                            examples = @ExampleObject(name = "sheet", summary = "An Etsy table of two rows",
                                    value = SHEET_CHECK_REQUEST))),
            responses = {
                    @ApiResponse(responseCode = "200", description = "One result per input row, in the order sent.",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = SheetCheckResult.class),
                                    examples = @ExampleObject(name = "sheet-result",
                                            summary = "One error row and one clean row", value = SHEET_CHECK_RESULT))),
                    @ApiResponse(responseCode = "400", description = "Invalid request (code `invalid-request`), unknown marketplace (`unknown-marketplace`) or an undeclared product type (`unknown-product-type`; the declared ones are in `known`).",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = {
                                            @ExampleObject(name = "invalid-request", value = PROBLEM_INVALID_REQUEST),
                                            @ExampleObject(name = "unknown-marketplace", value = PROBLEM_UNKNOWN_MARKETPLACE)})),
                    @ApiResponse(responseCode = "401", description = "Missing or invalid API key.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_UNAUTHORIZED))),
                    @ApiResponse(responseCode = "403", description = "The client's plan does not include the listing-rules pack (code `plan-not-allowed`; only where plans are on). Retrying does not help.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_PLAN_NOT_ALLOWED))),
                    @ApiResponse(responseCode = "413", description = "The request body is over the size limit (256 KB).",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = @ExampleObject(value = PROBLEM_TOO_LARGE))),
                    @ApiResponse(responseCode = "429", description = "Two different answers, told apart by `code`. `rate-limited`: too many requests for the calling client; retry after the Retry-After header. `quota-exceeded` (only where plans are on): the month's quota of the client's plan is used up; there is no Retry-After, and retrying before `resetAt` does not help. Rows already checked are still answered when the quota runs out in the middle of a run.",
                            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class),
                                    examples = {
                                            @ExampleObject(name = "rate-limited", value = PROBLEM_RATE_LIMITED),
                                            @ExampleObject(name = "quota-exceeded", value = PROBLEM_QUOTA_EXCEEDED)}))})
    public SheetCheckResult checkSheet(
            @Parameter(hidden = true) @RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) AuthenticatedClient client,
            @Valid @RequestBody SheetCheckRequest request) {
        return service.check(client.id(), request.marketplace(), request.scope(), request.columns(), request.rows(),
                request.mapping(), request.productType());
    }
}
