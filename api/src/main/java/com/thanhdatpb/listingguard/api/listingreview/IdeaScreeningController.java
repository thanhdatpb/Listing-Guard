package com.thanhdatpb.listingguard.api.listingreview;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.api.client.AuthenticatedClient;
import com.thanhdatpb.listingguard.api.listingreview.ListingReviewResponse.Level;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningProperties;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningRequest;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningResponse;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningService;
import com.thanhdatpb.listingguard.api.security.ApiKeyFilter;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.PhraseScreening;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The short form of phrase screening (ADR-145): the ideas that are not clear and why, and how many are. */
@RestController
@RequestMapping("/api/v1/phrase-screenings/short")
@Tag(name = "Listing reviews")
public class IdeaScreeningController {

    /** The most ideas listed, the worst first, so that the answer stays one a chat can read. */
    static final int MAX_LISTED = 50;

    private final PhraseScreeningService screening;
    private final PhraseScreeningProperties properties;
    private final ReviewSentences sentences;
    private final ReviewLog log;

    public IdeaScreeningController(PhraseScreeningService screening, PhraseScreeningProperties properties, ReviewSentences sentences, ReviewLog log) {
        this.screening = screening;
        this.properties = properties;
        this.sentences = sentences;
        this.log = log;
    }

    /** {@code level} is null when screening is off: nothing was looked at, so there is no result to read as fine. */
    public record ShortScreening(
            boolean enabled,
            @JsonInclude(JsonInclude.Include.NON_NULL) String message,
            @JsonInclude(JsonInclude.Include.NON_NULL) Level level,
            @JsonInclude(JsonInclude.Include.NON_NULL) String levelLabel,
            Completeness completeness,
            int clearCount,
            List<Idea> phrases,
            int omitted,
            @JsonInclude(JsonInclude.Include.NON_NULL) String disclaimer) {
    }

    public record Idea(String text, Level level, String levelLabel, Completeness completeness, String reason) {
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "screenPhrasesShort", summary = "Screen ideas and list only the ones that are not clear",
            description = """
                    The request of `POST /api/v1/phrase-screenings`, counted the same way. Answers the phrases that are not clear, the \
                    worst first and at most 50 of them, each with its level and one sentence why, and the count of the clear ones. A \
                    phrase that could not be checked in full is never counted as clear. When screening is off the answer is 200 with \
                    `enabled` false. May carry `X-Listing-Guard-Caller` as a review does.""")
    public ShortScreening screen(
            @Parameter(hidden = true) @RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) AuthenticatedClient client,
            @Parameter(hidden = true) @RequestAttribute(name = ApiKeyFilter.CALLER_ATTRIBUTE, required = false) String caller,
            @Parameter(hidden = true) @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String language,
            @Valid @RequestBody PhraseScreeningRequest request) {
        Locale locale = ReviewSentences.locale(language);
        if (!properties.enabled()) {
            return new ShortScreening(false, sentences.get(locale, "review.ideas.off"), null, null, Completeness.INCOMPLETE, 0, List.of(), 0, null);
        }
        PhraseScreeningResponse result = screening.screen(client, request);
        List<Idea> ideas = new ArrayList<>();
        int clear = 0;
        for (PhraseScreeningResponse.PhraseRowView row : result.phrases()) {
            if (row.verdict() == PhraseScreening.Verdict.CLEAR && row.completeness() == Completeness.COMPLETE) {
                clear++;
                continue;
            }
            Level level = row.verdict() == PhraseScreening.Verdict.BLOCK ? Level.NOW : Level.WATCH;
            ideas.add(new Idea(row.text(), level, sentences.level(locale, level), row.completeness(), reason(locale, row)));
        }
        ideas.sort(Comparator.comparing(Idea::level));
        Level level = !ideas.isEmpty() ? ideas.get(0).level() : result.completeness() == Completeness.COMPLETE ? Level.OK : Level.WATCH;
        log.record(UUID.randomUUID(), client.id(), caller, ReviewLog.IDEAS_TOOL, result.marketplace(), level, result.completeness(), ideas.size(),
                List.of());
        List<Idea> listed = ideas.subList(0, Math.min(MAX_LISTED, ideas.size()));
        return new ShortScreening(true, null, level, sentences.level(locale, level), result.completeness(), clear, listed,
                ideas.size() - listed.size(), sentences.get(locale, "review.disclaimer"));
    }

    /** One sentence for the worst finding of a phrase; a phrase without one is listed because it was not checked in full. */
    private String reason(Locale locale, PhraseScreeningResponse.PhraseRowView row) {
        return row.findings().stream()
                .filter(finding -> finding.source() == PhraseScreening.Source.WATCHLIST || finding.risk() == RiskLevel.HIGH
                        || finding.risk() == RiskLevel.MEDIUM)
                .min(Comparator.comparing((PhraseScreeningResponse.PhraseFindingView finding) -> finding.source() != PhraseScreening.Source.WATCHLIST)
                        .thenComparing(finding -> finding.risk() != RiskLevel.HIGH))
                .map(finding -> {
                    if (finding.source() == PhraseScreening.Source.WATCHLIST) {
                        return sentences.get(locale, "review.why.watchlist", finding.mark() == null ? row.text() : finding.mark());
                    }
                    if ("famous_name".equals(finding.ruleId())) {
                        return sentences.get(locale, "review.why.famous", finding.mark() == null ? row.text() : finding.mark());
                    }
                    if (finding.mark() == null) {
                        return sentences.get(locale, "review.why.context", row.text());
                    }
                    boolean similar = finding.matchType() == MatchType.FUZZY || finding.matchType() == MatchType.SOUND_ALIKE
                            || finding.matchType() == MatchType.WORD_ORDER_VARIANT;
                    return similar ? sentences.get(locale, "review.why.similar", row.text(), finding.mark())
                            : sentences.get(locale, "review.why.catalog", finding.mark());
                })
                .orElseGet(() -> sentences.get(locale, "review.ideas.incomplete"));
    }
}
