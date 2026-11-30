package com.thanhdatpb.listingguard.api.workspace.queue;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Exposure;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Score;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Tier;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The order of the work queue (ADR-073 §4), figure by figure and without a database. */
class QueueScoringTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");
    private static final UUID PROJECT = new UUID(0, 1);
    private static final UUID ACCOUNT = new UUID(0, 2);

    private record Level(Kind kind, boolean high) {
    }

    private static Unit unit(Kind kind, String key, String family, ListingStatus status, int children, boolean high, int daysAgo, UUID owner) {
        return new Unit(PROJECT, kind, key, ACCOUNT, "Shop", Marketplace.AMAZON, family, UUID.randomUUID(), family, status, owner, children, children, high, 0,
                NOW.minus(Duration.ofDays(daysAgo)), null, null, null, null, null, null, 0);
    }

    @Test
    void theScoreIsTheBaseTimesTheFactorOfTheMostExposedSetPlusAgeAndSize() {
        Score score = QueueScoring.score(Kind.ERROR, false, Exposure.APPROVED, 2, 3, 11);

        assertThat(score.base()).isEqualTo(70);
        assertThat(score.factor()).isEqualTo(1.3);
        assertThat(score.ageBonus()).isEqualTo(3);
        assertThat(score.sizeBonus()).as("one point for each started group of five children").isEqualTo(3);
        assertThat(score.total()).isEqualTo(97.0);
    }

    @Test
    void theBonusesStopAtTheirCaps() {
        Score score = QueueScoring.score(Kind.WARNING, false, Exposure.DRAFT, 1, 400, 500);

        assertThat(score.ageBonus()).isEqualTo(10);
        assertThat(score.sizeBonus()).isEqualTo(9);
        assertThat(score.total()).isEqualTo(25 + 10 + 9);
        assertThat(score.ageDays()).as("the age is said as it is").isEqualTo(400);
    }

    @Test
    void atTheSameExposureAgeAndSizeNeverLiftARiskOverTheLevelAbove() {
        List<Level> levels = List.of(new Level(Kind.MARK, true), new Level(Kind.ERROR, false), new Level(Kind.MARK, false), new Level(Kind.WARNING, false));
        for (Exposure exposure : Exposure.values()) {
            for (int i = 1; i < levels.size(); i++) {
                Level above = levels.get(i - 1);
                Level below = levels.get(i);
                double lowestAbove = QueueScoring.score(above.kind(), above.high(), exposure, 1, 0, 0).total();
                double highestBelow = QueueScoring.score(below.kind(), below.high(), exposure, 1, 1000, 1000).total();
                assertThat(highestBelow).as("%s under %s at %s", below, above, exposure).isLessThan(lowestAbove);
            }
        }
    }

    @Test
    void theTiersAndTheFactorsAreTheOnesOfTheRecord() {
        assertThat(QueueScoring.tier(Kind.MARK, true)).isEqualTo(Tier.TRADEMARK_HIGH);
        assertThat(QueueScoring.tier(Kind.MARK, false)).isEqualTo(Tier.TRADEMARK_MEDIUM);
        assertThat(QueueScoring.tier(Kind.ERROR, false)).isEqualTo(Tier.ERROR);
        assertThat(QueueScoring.tier(Kind.WARNING, false)).isEqualTo(Tier.WARNING);
        assertThat(QueueScoring.tier(Kind.WAITING, false)).isEqualTo(Tier.REVIEW);
        assertThat(QueueScoring.factor(Exposure.LIVE)).isEqualTo(QueueScoring.factor(Exposure.EXPORTED)).isEqualTo(1.5);
        assertThat(QueueScoring.factor(Exposure.APPROVED)).isEqualTo(1.3);
        assertThat(QueueScoring.factor(Exposure.WAITING)).isEqualTo(1.15);
        assertThat(QueueScoring.factor(Exposure.DRAFT)).isEqualTo(1.0);
        assertThat(Exposure.of(ListingStatus.READY_TO_EXPORT)).isEqualTo(Exposure.APPROVED);
        assertThat(Exposure.of(ListingStatus.CHANGES_REQUESTED)).isEqualTo(Exposure.DRAFT);
    }

    @Test
    void aGroupIsOneCauseOfOneProjectWithItsSetsChildrenOwnersAndOldestSet() {
        UUID owner = UUID.randomUUID();
        List<Group> groups = QueueModels.groups(List.of(
                unit(Kind.MARK, "C:zeta", "MUG-1", ListingStatus.DRAFT, 7, false, 2, owner),
                unit(Kind.MARK, "C:zeta", "MUG-2", ListingStatus.EXPORTED, 3, true, 5, null),
                unit(Kind.ERROR, "pack:AMAZON:title_too_long", "MUG-1", ListingStatus.DRAFT, 1, false, 1, owner)), NOW);

        assertThat(groups).hasSize(2);
        Group mark = groups.get(0);
        assertThat(mark.kind()).isEqualTo(Kind.MARK);
        assertThat(mark.tier()).as("one high finding makes the group high").isEqualTo(Tier.TRADEMARK_HIGH);
        assertThat(mark.sets()).isEqualTo(2);
        assertThat(mark.children()).isEqualTo(10);
        assertThat(mark.owners()).containsExactly(owner);
        assertThat(mark.unowned()).isEqualTo(1);
        assertThat(mark.since()).isEqualTo(NOW.minus(Duration.ofDays(5)));
        assertThat(mark.score().top()).isEqualTo(Exposure.EXPORTED);
        assertThat(mark.score().topSets()).isEqualTo(1);
        assertThat(mark.score().total()).isEqualTo(100 * 1.5 + 5 + 2);
    }

    @Test
    void aSetSentBackThatAlsoHasCommentsIsCountedOnce() {
        Group group = QueueModels.groups(List.of(
                unit(Kind.COMMENTS, "comments", "MUG-1", ListingStatus.CHANGES_REQUESTED, 4, false, 1, null),
                unit(Kind.COMMENTS, "comments", "MUG-1", ListingStatus.CHANGES_REQUESTED, 4, false, 1, null)), NOW).get(0);

        assertThat(group.sets()).isEqualTo(1);
        assertThat(group.children()).isEqualTo(4);
        assertThat(group.sentBack()).isEqualTo(1);
    }

    @Test
    void anExposedErrorComesBeforeATrademarkRiskOfADraftAndTiesNeverMove() {
        List<Unit> units = List.of(
                unit(Kind.MARK, "C:zeta", "A", ListingStatus.DRAFT, 1, true, 0, null),
                unit(Kind.ERROR, "b-rule", "B", ListingStatus.LIVE, 1, false, 0, null),
                unit(Kind.ERROR, "a-rule", "C", ListingStatus.LIVE, 1, false, 0, null));

        List<Group> groups = QueueModels.groups(units, NOW);

        assertThat(groups).extracting(Group::key).containsExactly("a-rule", "b-rule", "C:zeta");
        assertThat(QueueModels.groups(units.reversed(), NOW)).extracting(Group::key).containsExactly("a-rule", "b-rule", "C:zeta");
    }
}
