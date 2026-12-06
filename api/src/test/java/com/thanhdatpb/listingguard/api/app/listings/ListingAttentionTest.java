package com.thanhdatpb.listingguard.api.app.listings;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.app.listings.ListingAttention.Cause;
import com.thanhdatpb.listingguard.api.app.listings.ListingAttention.Severity;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** "Cần xử lý" is made of the queue's units and ordered by the queue's score: every figure here is stated, none is read from a screen. */
class ListingAttentionTest {

    private static final Instant NOW = Instant.parse("2026-12-06T00:00:00Z");
    private static final UUID PROJECT = UUID.fromString("00000000-0000-4000-8000-00000000a000");
    private static final UUID ACCOUNT = UUID.fromString("00000000-0000-4000-8000-00000000e001");

    private static UUID root(int n) {
        return UUID.fromString("00000000-0000-4000-8000-0000000000" + String.format("%02d", n));
    }

    private static Unit unit(Kind kind, int root, ListingStatus status, boolean high, String ruleId, int comments) {
        return new Unit(PROJECT, kind, kind + "-" + root, ACCOUNT, "Demo shop", Marketplace.AMAZON, "FAM-" + root, root(root), "SKU-" + root, status, null,
                1, 0, high, 0, NOW.minusSeconds(86_400L * 3), "Demomark", null, null, null, null, ruleId, comments);
    }

    @Test
    void aHighRiskMarkNeedsAttentionNowAndAMediumOneIsOnlyWorthALook() {
        var found = ListingAttention.of(List.of(unit(Kind.MARK, 1, ListingStatus.DRAFT, true, null, 0), unit(Kind.MARK, 2, ListingStatus.DRAFT, false, null, 0)), NOW);
        assertThat(found.get(root(1)).items().get(0)).extracting(ListingAttention.Item::cause, ListingAttention.Item::severity)
                .containsExactly(Cause.TRADEMARK, Severity.NOW);
        assertThat(found.get(root(2)).needsAttention()).isFalse();
        assertThat(ListingAttention.ordered(found)).containsExactly(root(1));
    }

    @Test
    void aMissingRequiredColumnIsNamedAsSuchAndAnyOtherErrorIsAnError() {
        var found = ListingAttention.of(List.of(unit(Kind.ERROR, 1, ListingStatus.DRAFT, false, "template_required_missing", 0),
                unit(Kind.ERROR, 2, ListingStatus.DRAFT, false, "title_too_long", 0)), NOW);
        assertThat(found.get(root(1)).has(Cause.MISSING)).isTrue();
        assertThat(found.get(root(2)).has(Cause.ERROR)).isTrue();
        assertThat(found.get(root(2)).items().get(0).argument()).isEqualTo("title_too_long");
    }

    @Test
    void commentsNobodyResolvedNeedAttentionAndAWarningDoesNot() {
        var found = ListingAttention.of(List.of(unit(Kind.COMMENTS, 1, ListingStatus.CHANGES_REQUESTED, false, null, 2),
                unit(Kind.WARNING, 2, ListingStatus.DRAFT, false, "title_keyword_stuffing", 0)), NOW);
        assertThat(found.get(root(1)).items().get(0)).extracting(ListingAttention.Item::cause, ListingAttention.Item::count).containsExactly(Cause.FEEDBACK, 2);
        assertThat(ListingAttention.ordered(found)).containsExactly(root(1));
    }

    @Test
    void theStatesOfWaitingAreNotCausesOfTheListing() {
        var found = ListingAttention.of(List.of(unit(Kind.WAITING, 1, ListingStatus.IN_REVIEW, false, null, 0), unit(Kind.CHANGES, 2, ListingStatus.CHANGES_REQUESTED, false, null, 0),
                unit(Kind.EXPORT, 3, ListingStatus.READY_TO_EXPORT, false, null, 0)), NOW);
        assertThat(found).isEmpty();
    }

    @Test
    void aSetTheExportCannotTakeIsHeldBackAndComesBeforeEverything() {
        var found = ListingAttention.of(List.of(unit(Kind.MARK, 1, ListingStatus.DRAFT, true, null, 0), unit(Kind.MARK, 2, ListingStatus.READY_TO_EXPORT, true, null, 0),
                unit(Kind.COMMENTS, 3, ListingStatus.CHANGES_REQUESTED, false, null, 1)), NOW);
        assertThat(found.get(root(2)).items().get(0).cause()).isEqualTo(Cause.BLOCKED);
        assertThat(found.get(root(1)).has(Cause.BLOCKED)).as("a draft is not about to be exported").isFalse();
        assertThat(ListingAttention.ordered(found).get(0)).isEqualTo(root(2));
        assertThat(ListingAttention.ordered(found)).containsExactlyInAnyOrder(root(1), root(2), root(3));
    }

    @Test
    void theOrderIsTheScoreAndATieGoesToTheIdSoItNeverMovesBetweenTwoReads() {
        var units = List.of(unit(Kind.MARK, 5, ListingStatus.DRAFT, true, null, 0), unit(Kind.MARK, 4, ListingStatus.DRAFT, true, null, 0),
                unit(Kind.MARK, 6, ListingStatus.DRAFT, true, null, 0));
        var first = ListingAttention.ordered(ListingAttention.of(units, NOW));
        var again = ListingAttention.ordered(ListingAttention.of(units.reversed(), NOW));
        assertThat(first).containsExactly(root(4), root(5), root(6));
        assertThat(again).isEqualTo(first);
    }

    @Test
    void theCauseFilterKeepsTheSetsThatHaveItInTheSameOrder() {
        var found = ListingAttention.of(List.of(unit(Kind.MARK, 1, ListingStatus.DRAFT, true, null, 0), unit(Kind.COMMENTS, 2, ListingStatus.CHANGES_REQUESTED, false, null, 1),
                unit(Kind.MARK, 3, ListingStatus.DRAFT, true, null, 0)), NOW);
        assertThat(ListingAttention.withCause(found, Cause.TRADEMARK)).containsExactly(root(1), root(3));
        assertThat(ListingAttention.withCause(found, Cause.FEEDBACK)).containsExactly(root(2));
        assertThat(ListingAttention.withCause(found, Cause.MISSING)).isEmpty();
    }

    @Test
    void theStripIsAHighRiskMarkOnALiveListingAndCountsTheOthers() {
        var units = List.of(unit(Kind.MARK, 1, ListingStatus.LIVE, true, null, 0), unit(Kind.MARK, 2, ListingStatus.LIVE, true, null, 0),
                unit(Kind.MARK, 3, ListingStatus.DRAFT, true, null, 0), unit(Kind.MARK, 4, ListingStatus.LIVE, false, null, 0));
        var live = ListingAttention.live(units, NOW).orElseThrow();
        assertThat(live.others()).isEqualTo(1);
        assertThat(live.unit().status()).isEqualTo(ListingStatus.LIVE);
        assertThat(ListingAttention.live(List.of(unit(Kind.MARK, 3, ListingStatus.DRAFT, true, null, 0)), NOW)).isEmpty();
    }
}
