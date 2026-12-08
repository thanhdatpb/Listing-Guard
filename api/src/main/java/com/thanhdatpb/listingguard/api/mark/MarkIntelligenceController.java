package com.thanhdatpb.listingguard.api.mark;

import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.security.ApiKeyFilter;
import com.thanhdatpb.listingguard.api.web.Problems;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Read-only mark intelligence endpoints (ADR-093 section 6): mark lookup, phrase screening and data versions.
 * API-key authenticated, rate limited, quota counted; they never store listing text.
 */
@RestController
@Tag(name = "mark-intelligence", description = "Read-only mark intelligence: lookup, phrase screening and data versions.")
public class MarkIntelligenceController {

    private final MarkIntelligenceService service;

    public MarkIntelligenceController(MarkIntelligenceService service) {
        this.service = service;
    }

    /**
     * Everything the deployment knows about one normalized mark text: distinctiveness stats, live serials (capped and
     * paged), owners, Nice classes, disclaimer flag, famous-entity match and USPTO TSDR source links.
     */
    @GetMapping("/api/v1/marks/lookup")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Mark intelligence for the normalized mark text."),
        @ApiResponse(responseCode = "400", description = "The text is blank or the page is out of range.", content = @Content),
        @ApiResponse(responseCode = "429", description = "Rate limit or quota exceeded.", content = @Content),
        @ApiResponse(responseCode = "503", description = "No catalog or bundle is served.", content = @Content)
    })
    public ResponseEntity<MarkLookupResult> lookup(
            @Parameter(hidden = true) @RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) AuthenticatedClient client,
            @RequestParam String text,
            @RequestParam(required = false) List<Integer> classes,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Positive @Max(100) int size) {
        if (text == null || text.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "text is required");
        }
        if (size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "size is at most 100");
        }
        return ResponseEntity.ok(service.lookup(client, text, classes, page, size));
    }

    /**
     * Up to N short phrases (keywords, print text), each with its candidates, score and reasons. Reuses phrase
     * screening; no phrase text is stored.
     */
    @PostMapping("/api/v1/marks/screen")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Per-phrase candidates with score and reasons."),
        @ApiResponse(responseCode = "400", description = "Too many phrases or an empty phrase.", content = @Content),
        @ApiResponse(responseCode = "429", description = "Rate limit or quota exceeded.", content = @Content),
        @ApiResponse(responseCode = "503", description = "No catalog or bundle is served.", content = @Content)
    })
    public ResponseEntity<MarkScreenResult> screen(
            @Parameter(hidden = true) @RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) AuthenticatedClient client,
            @Valid @RequestBody MarkScreenRequest request) {
        List<String> phrases = request.phrases();
        if (phrases == null || phrases.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "phrases is required");
        }
        return ResponseEntity.ok(service.screen(client, phrases));
    }

    /** The active catalog, bundle and scorer versions with dates and sources. */
    @GetMapping("/api/v1/data-versions")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Active catalog, bundle and scorer versions."),
        @ApiResponse(responseCode = "429", description = "Rate limit exceeded.", content = @Content)
    })
    public ResponseEntity<DataVersionsResult> dataVersions() {
        return ResponseEntity.ok(service.dataVersions());
    }

    public record MarkScreenRequest(@Schema(description = "Up to 25 short phrases to screen.") List<String> phrases) {
    }
}
