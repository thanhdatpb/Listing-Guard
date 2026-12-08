package com.thanhdatpb.listingguard.api.feedback;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The false positives of a client, for the "Cần chỉnh" tab (FP-1, ADR-088): the "báo nhầm" verdicts of the last
 * {@link FalsePositiveProperties#windowDays()} days, counted by watchlist entry, by rule and by catalog label, from Trademark,
 * from the keyword tab of Kiểm nhanh and from the Listing tab — all three write {@code finding_verdict} (ADR-034). A row with
 * more false positives than {@link FalsePositiveProperties#threshold()} needs adjustment. Nothing here changes a rule, a list
 * or a finding: it only counts, so the tab can decide what to fix. The verdicts of the listing workspace (ADR-068) are not
 * counted: they carry no finding address, so no entry or label can be resolved from them.
 */
@Service
public class FalsePositiveReviewService {

    /** One watchlist entry reviewers called a false positive. {@code entryId} is the entry the finding carried when the check ran. */
    @Schema(name = "FalsePositiveWatchlistRow")
    public record WatchlistRow(
            @Schema(description = "The entry the finding carried when the check ran; null when the finding carried none.")
            UUID entryId,
            @Schema(description = "The mark as the finding reported it.") String mark,
            @Schema(description = "How many reviewers called it a false positive in the window.") long falsePositives,
            @Schema(description = "How many verdicts it has in the window, of every kind.") long verdicts,
            @Schema(description = "More false positives than the threshold: it needs adjustment.") boolean needsAdjustment) {
    }

    /** One rule reviewers called a false positive, in one pack. */
    @Schema(name = "FalsePositiveRuleRow")
    public record RuleRow(
            @Schema(description = "The pack the verdicts belong to: `trademark-risk` or `listing-rules`.") String pack,
            @Schema(description = "The rule id.") String ruleId,
            @Schema(description = "How many reviewers called it a false positive in the window.") long falsePositives,
            @Schema(description = "How many verdicts it has in the window, of every kind.") long verdicts,
            @Schema(description = "More false positives than the threshold: it needs adjustment.") boolean needsAdjustment) {
    }

    /** One catalog label reviewers called a false positive. */
    @Schema(name = "FalsePositiveLabelRow")
    public record LabelRow(
            @Schema(description = "The matched mark the finding reported.") String mark,
            @Schema(description = "How many reviewers called it a false positive in the window.") long falsePositives,
            @Schema(description = "How many verdicts it has in the window, of every kind.") long verdicts,
            @Schema(description = "More false positives than the threshold: it needs adjustment.") boolean needsAdjustment) {
    }

    /** The whole review: the window it covers and the three counts, each most false positives first. */
    @Schema(name = "FalsePositiveReview")
    public record Review(
            @Schema(description = "The start of the window, inclusive.") Instant from,
            @Schema(description = "The end of the window, exclusive.") Instant toExclusive,
            @Schema(description = "How many days back from now the window covers.") int windowDays,
            @Schema(description = "How many false positives mark a row as needing adjustment: more than this many.") int threshold,
            List<WatchlistRow> watchlist,
            List<RuleRow> rules,
            List<LabelRow> labels) {
    }

    private final FeedbackStatsQueries queries;
    private final FalsePositiveProperties properties;
    private final Clock clock;

    public FalsePositiveReviewService(FeedbackStatsQueries queries, FalsePositiveProperties properties, Clock clock) {
        this.queries = queries;
        this.properties = properties;
        this.clock = clock;
    }

    /** The review of one client: its own verdicts only, in the configured window. */
    public Review review(UUID clientId) {
        Instant to = clock.instant();
        Instant from = to.minus(properties.windowDays(), ChronoUnit.DAYS);
        FeedbackStatsQueries.Scope scope = new FeedbackStatsQueries.Scope(clientId, from, to, null, to);
        int threshold = properties.threshold();
        List<WatchlistRow> watchlist = queries.falsePositivesByWatchlist(scope).stream()
                .map(row -> new WatchlistRow(row.entryId(), row.mark(), row.falsePositives(), row.verdicts(),
                        row.falsePositives() > threshold))
                .toList();
        List<RuleRow> rules = queries.falsePositivesByRule(scope).stream()
                .map(row -> new RuleRow(row.pack(), row.ruleId(), row.falsePositives(), row.verdicts(),
                        row.falsePositives() > threshold))
                .toList();
        List<LabelRow> labels = queries.falsePositivesByLabel(scope).stream()
                .map(row -> new LabelRow(row.mark(), row.falsePositives(), row.verdicts(), row.falsePositives() > threshold))
                .toList();
        return new Review(from, to, properties.windowDays(), threshold, watchlist, rules, labels);
    }
}
