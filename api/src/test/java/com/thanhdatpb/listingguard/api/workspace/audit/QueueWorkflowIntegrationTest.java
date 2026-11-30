package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Operation;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.PlanRow;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.RowStatus;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkRunStore;
import com.thanhdatpb.listingguard.api.workspace.bulk.ChangeImpact;
import com.thanhdatpb.listingguard.api.workspace.bulk.PreviewJobs;
import com.thanhdatpb.listingguard.api.workspace.queue.EvidenceService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueScoring;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The work queue, the bulk fix and its undo, the evidence and the impact of a change (ADR-073), each checked in the database. */
class QueueWorkflowIntegrationTest extends QueueBase {

    @Test
    void theGroupOfAMarkHasTheSetsAndChildrenTheDatabaseHasAndTheQueueIsInTheOrderOfTheScore() {
        Marked m = marked();

        List<Group> groups = groups(m.w().lead(), m.w().alpha().id(), false);

        Group mark = markGroup(m.w().lead(), m.w());
        assertThat(listingsWithMark(m.w())).containsExactlyInAnyOrderElementsOf(ids(m.children()));
        assertThat(mark.sets()).isEqualTo(2);
        assertThat(mark.rows()).isEqualTo(listingsWithMark(m.w()).size());
        assertThat(mark.children()).isEqualTo(5);
        assertThat(mark.owners()).containsExactly(m.w().seller().getId());
        assertThat(mark.since()).isNotNull();
        assertThat(mark.lead().watchlistEntry()).as("the source of the mark is its entry of the watchlist").isNotNull();
        assertThat(mark.score().total()).isEqualTo(QueueScoring.score(Kind.MARK, mark.score().base() == 100, mark.score().top(), mark.score().topSets(),
                mark.score().ageDays(), mark.children()).total());
        assertThat(groups).extracting(group -> group.score().total()).isSortedAccordingTo(java.util.Comparator.reverseOrder());
        Long seen = jdbc.queryForObject("SELECT count(*) FROM workspace_listing_finding f JOIN workspace_listing l ON l.id = f.listing_id WHERE l.client_id = ? "
                + "AND f.first_seen_at IS NULL", Long.class, m.w().client());
        assertThat(seen).as("every finding stored while the queue is on says since when it is there").isZero();
    }

    @Test
    void theFiguresAddedUpInTheDatabaseAreThoseOfTheSetsReadOneByOne() {
        Marked m = marked();
        var w = m.w();
        // sets that differ in everything the figures are added up by: who has them, where they stand, how old the cause is, a second cause and a row that is new
        nextRequest();
        queue.assign(actorOf(w.lead()), w.alpha().id(), List.of(m.second().get(0).id()), w.otherSeller().getId());
        edit(w, m.first().get(1), Map.of("item_name", MARK + " " + "very long mug name ".repeat(15)));
        audit();
        jdbc.update("UPDATE workspace_listing SET status = 'EXPORTED' WHERE client_id = ? AND (sku = 'CUP-P' OR parent_sku = 'CUP-P')", w.client());
        jdbc.update("UPDATE workspace_listing_finding SET first_seen_at = now() - interval '4 days' WHERE listing_id = ?", m.second().get(2).id());
        // the parent of a set has a finding of the mark too: a row of the set that is no child
        jdbc.update("INSERT INTO workspace_listing_finding (client_id, listing_id, position, pack, rule_id, level, source, field, mark, message, is_new, "
                + "watchlist_entry, first_seen_at) SELECT f.client_id, ?, 90, f.pack, f.rule_id, f.level, f.source, f.field, f.mark, f.message, f.is_new, "
                + "f.watchlist_entry, f.first_seen_at FROM workspace_listing_finding f WHERE f.listing_id = ? AND lower(f.mark) = lower(?) LIMIT 1",
                m.second().get(0).id(), m.second().get(1).id(), MARK);

        List<Group> added = groups(w.lead(), w.alpha().id(), false).stream().filter(group -> group.kind().fixable()).toList();

        assertThat(added).hasSizeGreaterThanOrEqualTo(2);
        Group mark = added.stream().filter(group -> group.kind() == Kind.MARK).findFirst().orElseThrow();
        assertThat(mark.rows()).isEqualTo(6);
        assertThat(mark.children()).as("the parent is a row, not a child").isEqualTo(5);
        for (Group group : added) {
            nextRequest();
            Group one = queue.group(actorOf(w.lead()), w.alpha().id(), group.kind(), group.key(), false).orElseThrow();
            assertThat(group.sets()).as(group.key()).isEqualTo(one.sets()).isEqualTo(one.units().size());
            assertThat(group.rows()).as(group.key()).isEqualTo(one.rows());
            assertThat(group.children()).as(group.key()).isEqualTo(one.children());
            assertThat(group.freshRows()).as(group.key()).isEqualTo(one.freshRows());
            assertThat(group.exposure()).as(group.key()).isEqualTo(one.exposure());
            assertThat(group.owners()).as(group.key()).containsExactlyInAnyOrderElementsOf(one.owners());
            assertThat(group.unowned()).as(group.key()).isEqualTo(one.unowned());
            assertThat(group.since()).as(group.key()).isEqualTo(one.since());
            assertThat(group.score()).as(group.key()).isEqualTo(one.score());
            assertThat(group.tier()).as(group.key()).isEqualTo(one.tier());
        }
    }

    @Test
    void theAgeOfAFindingStaysWhenTheListingIsAuditedAgain() {
        Marked m = marked();
        Listing child = m.first().get(1);
        jdbc.update("UPDATE workspace_listing_finding SET first_seen_at = now() - interval '6 days' WHERE listing_id = ?", child.id());

        edit(m.w(), child, Map.of("bullet_point2", "Easy to wash by hand"));
        audit();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_finding WHERE listing_id = ? AND lower(mark) = lower(?) "
                + "AND first_seen_at < now() - interval '5 days'", Long.class, child.id(), MARK)).isPositive();
        assertThat(markGroup(m.w().lead(), m.w()).score().ageDays()).isGreaterThanOrEqualTo(5);
    }

    @Test
    void aSellerStartsWithTheirOwnSetsAReviewerSeesOnlyTheReviewAndOnlyWhoMayFixIsOfferedAFix() {
        Marked m = marked();
        var w = m.w();
        UUID alpha = w.alpha().id();

        assertThat(groups(w.seller(), alpha, true)).anyMatch(group -> group.kind() == Kind.MARK && group.sets() == 2);
        assertThat(groups(w.otherSeller(), alpha, true)).as("none of the sets is theirs").isEmpty();
        assertThat(groups(w.otherSeller(), alpha, false)).as("the whole project, to read").anyMatch(group -> group.kind() == Kind.MARK);
        assertThat(groups(w.reviewer(), alpha, false)).as("a reviewer is not shown findings").noneMatch(group -> group.kind().fixable());
        nextRequest();
        assertThat(queue.startsWithOwn(actorOf(w.seller()), List.of(alpha))).isTrue();
        assertThat(queue.startsWithOwn(actorOf(w.lead()), List.of(alpha))).isFalse();
        assertThat(queue.mayFix(actorOf(w.seller()), alpha, true)).isTrue();
        assertThat(queue.mayFix(actorOf(w.seller()), alpha, false)).isFalse();
        assertThat(queue.mayFix(actorOf(w.reviewer()), alpha, false)).isFalse();
        assertThat(queue.mayFix(actorOf(w.outsider()), alpha, true)).isFalse();
        nextRequest();
        assertThat(queue.mayFix(actorOf(w.lead()), alpha, false)).isTrue();
    }

    @Test
    void aSetSentToReviewIsWorkOfTheReviewerAndOfItsSeller() {
        Set_ s = cleanSet(2);
        sent(s);

        Group waiting = groups(s.w().reviewer(), s.w().alpha().id(), false).stream().filter(group -> group.kind() == Kind.WAITING).findFirst().orElseThrow();

        assertThat(waiting.sets()).isEqualTo(1);
        assertThat(waiting.children()).isEqualTo(2);
        assertThat(groups(s.w().seller(), s.w().alpha().id(), true)).extracting(Group::kind).contains(Kind.WAITING);
    }

    @Test
    void anApprovedSetWaitsForItsExportAndOneThatChangedForItsApproval() {
        Set_ s = cleanSet(2);
        approved(s);

        assertThat(groups(s.w().lead(), s.w().alpha().id(), false)).extracting(Group::kind).contains(Kind.EXPORT).doesNotContain(Kind.CHANGES);

        edit(s.w(), s.child(1), Map.of("item_name", "Plain mug with a better title"));

        Group changes = groups(s.w().lead(), s.w().alpha().id(), false).stream().filter(group -> group.kind() == Kind.CHANGES).findFirst().orElseThrow();
        assertThat(changes.rows()).isEqualTo(1);
    }

    @Test
    void givingAGroupToSomeoneChangesWhoIsResponsibleForEverySetAndItsHistorySaysIt() {
        Marked m = marked();
        var w = m.w();
        long before = historyRows(m.first().get(1));
        nextRequest();

        QueueService.Assigned done = queue.assign(actorOf(w.lead()), w.alpha().id(), List.of(m.first().get(0).id()), w.otherSeller().getId());

        assertThat(done.sets()).isEqualTo(1);
        assertThat(done.rows()).isEqualTo(3);
        assertThat(done.refused()).isEmpty();
        assertThat(refresh(m.first())).extracting(Listing::ownerAccountId).containsOnly(w.otherSeller().getId());
        assertThat(refresh(m.second())).extracting(Listing::ownerAccountId).containsOnly(w.seller().getId());
        assertThat(historyRows(m.first().get(1))).isEqualTo(before + 1);
        assertThat(jdbc.queryForObject("SELECT change_kind FROM workspace_listing_history WHERE listing_id = ? ORDER BY id DESC LIMIT 1", String.class, m.first().get(1).id()))
                .isEqualTo("OWNER");
        nextRequest();
        assertThatThrownBy(() -> queue.assign(actorOf(w.seller()), w.alpha().id(), List.of(m.second().get(0).id()), w.seller().getId()))
                .isInstanceOf(WorkspaceException.class).extracting(e -> ((WorkspaceException) e).code()).isEqualTo("forbidden");
    }

    @Test
    void aPreviewWritesNothingAndSaysWhatItWouldChangeCellByCell() {
        Marked m = marked();
        Map<String, Long> before = snapshot(m.w().client());

        PreviewJobs.Job job = previewOfMark(m.w().lead(), m.w(), replace(MARK, "Plain"));

        assertThat(snapshot(m.w().client())).isEqualTo(before);
        assertThat(job.plan().rows()).hasSize(5).allMatch(row -> row.status() == RowStatus.CHANGE);
        PlanRow row = rowsOf(job).get(m.first().get(1).id());
        assertThat(row.cells()).as("only the cells the findings of the mark are in").extracting(BulkModels.CellChange::key).containsExactly("item_name");
        assertThat(row.cells().get(0).after()).isEqualTo("Plain mug " + m.first().get(1).sku());
        var impact = BulkModels.Impact.of(job.plan(), job.excluded(), 20);
        assertThat(impact.sets()).isEqualTo(2);
        assertThat(impact.rows()).isEqualTo(5);
        assertThat(impact.children()).isEqualTo(5);
    }

    @Test
    void aWholeWordLeavesALongerWordAsItIsAndAColumnWithoutAFindingIsNotWritten() {
        Marked m = marked();
        Listing child = m.first().get(1);
        edit(m.w(), child, Map.of("item_name", MARK + " mug and " + MARK + "ish cup"));
        audit();

        apply(m.w().lead(), previewOfMark(m.w().lead(), m.w(), replace(MARK, "Plain")));

        assertThat(title(child)).isEqualTo("Plain mug and " + MARK + "ish cup");
        assertThat(fresh(child).data().get("brand_name")).isEqualTo("Zeta Brand");
        assertThat(fresh(child).data().get("bullet_point1")).isEqualTo("Holds hot drinks");
    }

    @Test
    void applyingWritesTheChosenRowsSetBySetUnderTheCodeOfTheRun() {
        Marked m = marked();
        Listing kept = m.second().get(1);
        PreviewJobs.Job job = previewOfMark(m.w().lead(), m.w(), replace(MARK, "Plain"));
        job.excluded().add(kept.id());

        UUID run = apply(m.w().lead(), job);

        for (Listing child : m.children()) {
            assertThat(title(child)).startsWith(child.id().equals(kept.id()) ? MARK : "Plain");
        }
        nextRequest();
        BulkRunStore.Run done = bulk.run(actorOf(m.w().lead()), run);
        assertThat(done.rows()).isEqualTo(4);
        assertThat(done.sets()).isEqualTo(2);
        assertThat(done.clean() + done.withFindings()).isEqualTo(4);
        assertThat(jdbc.queryForList("SELECT kind FROM workspace_family_save WHERE client_id = ? AND bulk_run_id = ?", String.class, m.w().client(), run))
                .containsExactly("BULK", "BULK");
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT listing_id) FROM workspace_listing_history WHERE client_id = ? AND bulk_run_id = ?", Long.class,
                m.w().client(), run)).isEqualTo(4);
        assertThatThrownBy(() -> apply(m.w().lead(), job)).isInstanceOf(WorkspaceException.class).extracting(e -> ((WorkspaceException) e).code())
                .isEqualTo("bulk.applied");
        // the audit is told after the commit: once it ran, the written rows no longer have the mark
        audit();
        assertThat(listingsWithMark(m.w())).containsExactly(kept.id());
    }

    @Test
    void aRowSomeoneElseChangedAfterThePreviewIsLeftAsItIs() {
        Marked m = marked();
        PreviewJobs.Job job = previewOfMark(m.w().lead(), m.w(), replace(MARK, "Plain"));
        Listing raced = m.first().get(2);
        edit(m.w(), raced, Map.of("item_name", MARK + " changed by someone else"));

        UUID run = apply(m.w().lead(), job);

        assertThat(title(raced)).isEqualTo(MARK + " changed by someone else");
        BulkRunStore.Row row = runRow(m.w().lead(), run, raced);
        assertThat(row.outcome()).isEqualTo(BulkRunStore.SKIPPED);
        assertThat(row.skipReason()).isEqualTo("STALE");
        assertThat(title(m.first().get(1))).startsWith("Plain");
    }

    @Test
    void aSetThePersonMayNotChangeIsLeftOutAndSaidSo() {
        Marked m = marked();
        var w = m.w();
        nextRequest();
        queue.assign(actorOf(w.lead()), w.alpha().id(), List.of(m.second().get(0).id()), w.otherSeller().getId());
        Group group = markGroup(w.lead(), w);
        List<BulkModels.Target> everything = targets(w.lead(), w, group, false);

        PreviewJobs.Job job = preview(w.seller(), new BulkModels.Request(w.alpha().id(), group.kind(), group.key(), everything, replace(MARK, "Plain")));

        assertThat(rowsOf(job).get(m.second().get(1).id()).status()).isEqualTo(RowStatus.FORBIDDEN);
        UUID run = apply(w.seller(), job);
        assertThat(title(m.first().get(1))).startsWith("Plain");
        assertThat(title(m.second().get(1))).startsWith(MARK);
        assertThat(runRow(w.seller(), run, m.second().get(1)).skipReason()).isEqualTo("FORBIDDEN");
    }

    @Test
    void aSetThatWaitedIsADraftAgainAndTheRowsOfAnApprovedSetThatChangedAreNotApproved() {
        Marked m = marked();
        var w = m.w();
        // clean results, so that both sets may be sent: the findings stay stored, only the counts the gate reads are cleared
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, new_count = 0, state = 'CLEAN', trademark_reason = 'RAN' "
                + "WHERE account_id = ?", m.shop().id());
        Set_ waits = new Set_(w, m.shop(), m.first());
        Set_ done = new Set_(w, m.shop(), m.second());
        nextRequest();
        sent(waits);
        sent(done);
        assertThat(approve(w.reviewer(), done).done()).isTrue();
        String approvedBefore = approvedHash(m.second().get(1));

        apply(w.lead(), previewOfMark(w.lead(), w, replace(MARK, "Plain")));

        assertThat(fresh(m.first().get(0)).status()).isEqualTo(ListingStatus.DRAFT);
        assertThat(reviewStore.pending(w.client(), m.first().get(0).id())).isEmpty();
        assertThat(approvedHash(m.second().get(1))).isEqualTo(approvedBefore).isNotEqualTo(fresh(m.second().get(1)).contentHash());
        assertAligned(w);
    }

    @Test
    void anUndoPutsBackWhatWasNotChangedSinceAsANewVersionAndNamesTheRest() {
        Marked m = marked();
        var w = m.w();
        Listing edited = m.first().get(1);
        Listing restored = m.first().get(2);
        String original = restored.data().get("item_name");
        UUID run = apply(w.lead(), previewOfMark(w.lead(), w, replace(MARK, "Plain")));
        edit(w, edited, Map.of("item_name", "Edited after the run"));
        long versions = historyRows(restored);
        nextRequest();

        BulkRunStore.Run undone = bulk.undo(actorOf(w.lead()), run);

        assertThat(undone.undone()).isTrue();
        assertThat(undone.restored()).isEqualTo(4);
        assertThat(title(restored)).isEqualTo(original);
        assertThat(title(edited)).isEqualTo("Edited after the run");
        assertThat(runRow(w.lead(), run, edited).undoOutcome()).isEqualTo("EDITED");
        assertThat(runRow(w.lead(), run, restored).undoOutcome()).isEqualTo("RESTORED");
        assertThat(historyRows(restored)).as("the version of the run stays: the restore is a new one").isGreaterThan(versions);
        assertThat(jdbc.queryForList("SELECT kind FROM workspace_family_save WHERE client_id = ? AND bulk_run_id = ? AND kind = 'UNDO'", String.class, w.client(), run))
                .hasSize(2);
        nextRequest();
        assertThatThrownBy(() -> bulk.undo(actorOf(w.lead()), run)).extracting(e -> ((WorkspaceException) e).code()).isEqualTo("bulk.undone");
        assertAligned(w);
    }

    @Test
    void anUndoIsForWhoMadeTheRunOrLeadsTheProjectAndOnlyInItsTime() {
        Marked m = marked();
        var w = m.w();
        UUID run = apply(w.lead(), previewOfMark(w.lead(), w, replace(MARK, "Plain")));
        nextRequest();

        assertThatThrownBy(() -> bulk.undo(actorOf(w.seller()), run)).extracting(e -> ((WorkspaceException) e).code()).isEqualTo("forbidden");
        nextRequest();
        assertThatThrownBy(() -> bulk.undo(actorOf(w.outsider()), run)).extracting(e -> ((WorkspaceException) e).code()).isEqualTo("listing.unknown");
        jdbc.update("UPDATE workspace_bulk_run SET created_at = now() - interval '2 days', undo_until = now() - interval '1 day' WHERE id = ?", run);
        nextRequest();
        assertThatThrownBy(() -> bulk.undo(actorOf(w.lead()), run)).extracting(e -> ((WorkspaceException) e).code()).isEqualTo("bulk.expired");
        assertThat(title(m.first().get(1))).startsWith("Plain");
    }

    @Test
    void fillingWritesOnlyTheEmptyCellsOfTheChosenColumn() {
        Marked m = marked();
        var w = m.w();
        Listing empty = m.first().get(1);
        edit(w, empty, Map.of("generic_keywords", ""));
        BulkModels.Spec fill = new BulkModels.Spec(Operation.FILL, null, "mug gift", false, false, List.of(), "generic_keywords", null);
        List<BulkModels.Target> chosen = ids(m.first()).stream().map(id -> new BulkModels.Target(id, java.util.Set.of())).toList();

        PreviewJobs.Job job = preview(w.lead(), new BulkModels.Request(w.alpha().id(), null, null, chosen, fill));

        assertThat(job.plan().rows().stream().filter(PlanRow::changes)).extracting(PlanRow::listingId).containsExactly(empty.id());
        apply(w.lead(), job);
        assertThat(fresh(empty).data().get("generic_keywords")).isEqualTo("mug gift");
        assertThat(fresh(m.first().get(2)).data().get("generic_keywords")).isEqualTo("mug cup kitchen");
    }

    @Test
    void aPreviewReadsMoreListingsThanOneTestOfThePageAndIsNotHeldByTheLimitOfItsButton() {
        var w = world();
        var shop = amazonShop(w, "Amazon Alpha");
        List<Listing> all = new ArrayList<>(family(w, shop, "BIG-A", 40));
        all.addAll(family(w, shop, "BIG-B", 40));
        audit();
        List<BulkModels.Target> chosen = ids(all).stream().map(id -> new BulkModels.Target(id, java.util.Set.of())).toList();
        BulkModels.Spec spec = new BulkModels.Spec(Operation.REPLACE, "Plain", "Simple", true, true, List.of("item_name"), null, null);
        BulkModels.Request request = new BulkModels.Request(w.alpha().id(), null, null, chosen, spec);

        // the button "Test" of a page is allowed six times a minute here: the preview is not that button
        for (int i = 0; i < 7; i++) {
            PreviewJobs.Job job = preview(w.lead(), request);
            assertThat(job.plan().rows()).hasSize(82);
            assertThat(job.plan().rows().stream().filter(PlanRow::changes).count()).isEqualTo(82);
        }
    }

    @Test
    void aPersonHasTheRunsOfTheirProjectsAndNoOther() {
        Marked m = marked();
        var w = m.w();
        UUID run = apply(w.lead(), previewOfMark(w.lead(), w, replace(MARK, "Plain")));
        nextRequest();

        assertThat(bulk.run(actorOf(w.seller()), run).rows()).isEqualTo(5);
        nextRequest();
        assertThatThrownBy(() -> bulk.rows(actorOf(w.outsider()), run)).extracting(e -> ((WorkspaceException) e).code()).isEqualTo("listing.unknown");
        var other = world();
        nextRequest();
        assertThatThrownBy(() -> bulk.run(actorOf(other.owner()), run)).as("another client").extracting(e -> ((WorkspaceException) e).code())
                .isEqualTo("listing.unknown");
    }

    @Test
    void theEvidenceOfATrademarkNamesTheMarkAndTheEntryOfTheWatchlistAndAnOldResultIsNotShown() {
        Marked m = marked();
        var w = m.w();
        Group group = markGroup(w.lead(), w);
        nextRequest();

        EvidenceService.Evidence one = evidence.ofGroup(actorOf(w.lead()), w.alpha().id(), Kind.MARK, group.key());

        assertThat(one.trademark()).isNotNull();
        assertThat(one.trademark().mark()).isEqualToIgnoringCase(MARK);
        assertThat(one.watch()).isNotNull();
        assertThat(one.watch().note()).isEqualTo("synthetic");
        assertThat(one.listingId()).as("the evidence of a group is of no listing").isNull();
        assertThat(one.message()).isNull();
        QueueStore.HitListing hit = queue.targets(actorOf(w.lead()), w.alpha().id(), Kind.MARK, group.key(), false).get(0);
        nextRequest();
        assertThat(evidence.of(actorOf(w.seller()), hit.listingId(), hit.position().intValue(), hit.inputHash()).sku()).isNotBlank();
        assertThatThrownBy(() -> evidence.of(actorOf(w.lead()), hit.listingId(), hit.position().intValue(), "f".repeat(64)))
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("evidence.stale");
        nextRequest();
        assertThatThrownBy(() -> evidence.of(actorOf(w.outsider()), hit.listingId(), hit.position().intValue(), hit.inputHash()))
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("listing.unknown");
    }

    @Test
    void theImpactOfAMarkOfTheWatchlistIsCountedAndNothingIsWritten() {
        var w = world();
        var shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 3);
        serve("impact", "Unrelatedmark");
        edit(w, set.get(1), Map.of("item_name", MARK + " mug"));
        edit(w, set.get(2), Map.of("bullet_point1", "A " + MARK + " mug"));
        audit();
        nextRequest();
        Map<String, Long> before = snapshot(w.client());

        ChangeImpact.WatchImpact watch = impacts.watchlist(actorOf(w.lead()), w.alpha().id(), null, MARK, List.of());

        assertThat(watch.listings()).isEqualTo(2);
        assertThat(watch.sets()).isEqualTo(1);
        assertThat(watch.newRisk() + watch.neverAudited()).isEqualTo(2);
        assertThat(snapshot(w.client())).isEqualTo(before);
        nextRequest();
        assertThatThrownBy(() -> impacts.watchlist(actorOf(w.seller()), w.alpha().id(), null, MARK, List.of()))
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("forbidden");
    }

    @Test
    void aNewLevelOfARuleSaysHowManyFindingsMoveKeepsTheFalsePositivesAndTheQueueSaysWhoseCounted() {
        Marked m = marked();
        var w = m.w();
        // a title longer than the marketplace takes: a finding of a rule of the listing pack
        edit(w, m.first().get(1), Map.of("item_name", MARK + " " + "very long mug name ".repeat(15)));
        audit();
        Map<String, Object> finding = jdbc.queryForList("SELECT f.rule_id, f.position, a.input_hash, l.id AS listing_id, f.level FROM workspace_listing_finding f "
                + "JOIN workspace_listing l ON l.id = f.listing_id JOIN workspace_listing_audit a ON a.listing_id = l.id WHERE l.client_id = ? "
                + "AND f.pack = 'listing-rules' ORDER BY f.id LIMIT 1", w.client()).stream().findFirst().orElse(null);
        assertThat(finding).as("the synthetic listings of an Amazon set have at least one finding of a rule of the listing pack").isNotNull();
        String rule = (String) finding.get("rule_id");
        String key = "listing-rules:AMAZON:" + rule;
        Long stored = jdbc.queryForObject("SELECT count(*) FROM workspace_listing_finding f JOIN workspace_listing l ON l.id = f.listing_id WHERE l.client_id = ? "
                + "AND f.rule_id = ?", Long.class, w.client(), rule);
        nextRequest();
        Map<String, Long> before = snapshot(w.client());
        String to = "info".equals(finding.get("level")) ? "WARNING" : "INFO";

        ChangeImpact.RuleImpact impact = impacts.rule(actorOf(w.lead()), w.alpha().id(), key, to);

        assertThat(impact.findings()).isEqualTo(stored);
        assertThat(impact.changing()).isPositive();
        assertThat(snapshot(w.client())).isEqualTo(before);

        jdbc.update("INSERT INTO workspace_finding_verdict (client_id, listing_id, account_id, input_hash, finding_position, pack_id, rule_id, marketplace, source, "
                + "finding_level, analysis_version, verdict) VALUES (?, ?, ?, ?, ?, 'listing-rules', ?, 'AMAZON', 'RULE', 'warning', ?, 'FALSE_POSITIVE')",
                w.client(), finding.get("listing_id"), w.seller().getId(), finding.get("input_hash"), finding.get("position"), rule, "a".repeat(64));
        nextRequest();
        profileService.setLevel(actorOf(w.lead()), w.alpha().id(), key, to, "Reported as a false positive");

        assertThat(jdbc.queryForObject("SELECT false_positives FROM workspace_rule_event WHERE client_id = ? AND rule_key = ?", Integer.class, w.client(), key))
                .isEqualTo(1);
        nextRequest();
        List<QueueStore.RuleChange> seller = queue.ruleChanges(actorOf(w.seller()), List.of(w.alpha().id()));
        assertThat(seller).hasSize(1);
        assertThat(seller.get(0).falsePositives()).isEqualTo(1);
        assertThat(seller.get(0).yours()).isTrue();
        nextRequest();
        assertThat(queue.ruleChanges(actorOf(w.otherSeller()), List.of(w.alpha().id()))).allMatch(change -> !change.yours());
    }
}
