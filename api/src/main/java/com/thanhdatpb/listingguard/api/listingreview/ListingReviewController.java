package com.thanhdatpb.listingguard.api.listingreview;

import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.security.ApiKeyFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/listing-reviews")
@Tag(name = "Listing reviews")
public class ListingReviewController {

    private final ListingReviewService service;

    public ListingReviewController(ListingReviewService service) {
        this.service = service;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "reviewListing", summary = "Review one listing and answer short",
            description = """
                    Runs the listing rules, the trademark check and, for `printed_text`, the printed-text check, and answers one level \
                    (`NOW` "Cần sửa ngay", `WATCH` "Nên xem", `OK` "Ổn") with at most five causes. A field that is not given is listed \
                    under `notChecked`. An answer whose `completeness` is `INCOMPLETE` is never `OK`. The sentences are Vietnamese, or \
                    English with `Accept-Language: en`. The listing rules and trademark checks are stored and counted as `/checks` and \
                    `/trademark-checks` count them. A reference warning, not legal advice.

                    A key that may name its caller (an operator's setting) may send `X-Listing-Guard-Caller` with the e-mail address of \
                    the person; from any other key the header is refused with 400 `caller-not-allowed`.""",
            parameters = @Parameter(name = ApiKeyFilter.CALLER_HEADER, in = ParameterIn.HEADER, required = false,
                    description = "The e-mail address of the person asking; only for a key with the right to name its caller."))
    public ListingReviewResponse review(
            @Parameter(hidden = true) @RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) AuthenticatedClient client,
            @Parameter(hidden = true) @RequestAttribute(name = ApiKeyFilter.CALLER_ATTRIBUTE, required = false) String caller,
            @Parameter(hidden = true) @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String language,
            @Valid @RequestBody ListingReviewRequest request) {
        return service.review(client.id(), caller, request, ReviewSentences.locale(language));
    }
}
