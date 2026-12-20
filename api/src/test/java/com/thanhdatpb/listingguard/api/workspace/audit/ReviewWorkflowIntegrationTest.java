package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowInput;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.QueueRow;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Round;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.BulkItem;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.BulkResult;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.SubmitOutcome;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.SubmitResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The review workflow (ADR-072) against the database: every test reads the final state of the tables, not only what a method returned. The moves of the status and
 * who may make them, the approval of exactly the rows that were seen, what a change after the approval costs, what leaves in an export, and that a set is never half
 * of one status.
 */
class ReviewWorkflowIntegrationTest extends ReviewBase {

    @Autowired
    private com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges familyChanges;
    @Autowired
    private ProjectService projects;

    private static String code(Throwable e) {
        return ((WorkspaceException) e).code();
    }

    private static boolean allowed(Runnable work) {
        try {
            work.run();
            return true;
        } catch (WorkspaceException e) {
            return false;
        }
    }

    @Test
    void sendingMovesTheWholeSetOnceAndKeepsWhoSentItAndWhen() {
        Set_ s = cleanSet(2);

        Round round = sent(s);

        assertThat(statusesOf(s)).containsOnly("IN_REVIEW");
        assertThat(round.submittedBy()).isEqualTo(s.w().seller().getId());
        assertThat(round.submittedAt()).isNotNull();
        assertThat(round.rowsNew()).isEqualTo(3);
        assertThat(round.rowsChanged()).isZero();
        assertThat(round.fromStatus()).isEqualTo("DRAFT");
        assertThat(jdbc.queryForMap("SELECT kind, detail, changed, saved_by FROM workspace_family_save WHERE client_id = ?", s.w().client()))
                .containsEntry("kind", "STATUS").containsEntry("detail", "IN_REVIEW").containsEntry("changed", 3).containsEntry("saved_by", s.w().seller().getId());
        assertThat(jdbc.queryForList("SELECT DISTINCT changed_by FROM workspace_listing_history WHERE client_id = ? AND change_kind = 'STATUS' AND status = 'IN_REVIEW'",
                UUID.class, s.w().client())).containsExactly(s.w().seller().getId());
        assertAligned(s.w());
        assertThat(send(s.w().seller(), s).result()).isEqualTo(SubmitResult.WAITING);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_review WHERE client_id = ?", Long.class, s.w().client())).isEqualTo(1);
    }

    @Test
    void aRowTheGateHoldsBackKeepsTheSetAndOnlyALeadOpensItWithAReason() {
        Set_ s = cleanSet(2);
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 1, state = 'ERROR' WHERE listing_id = ?", s.child(2).id());

        SubmitOutcome held = send(s.w().seller(), s);

        assertThat(held.result()).isEqualTo(SubmitResult.BLOCKED);
        assertThat(held.blockers()).extracting(ReviewModels.Blocker::sku).containsExactly("MUG-P-02");
        assertThat(held.blockers().get(0).verdict().blocks()).containsExactly(ListingStatusService.Block.ERROR);
        assertThat(statusesOf(s)).containsOnly("DRAFT");
        assertThat(reviewStore.latest(s.w().client(), s.parent().id())).isEmpty();
        // a seller does not open the gate, with a reason or without one
        assertThatThrownBy(() -> reviews.send(actorOf(s.w().seller()), List.of(s.parent().id()), true, "ship it"))
                .isInstanceOf(WorkspaceException.class).satisfies(e -> assertThat(code(e)).isEqualTo("review.open.lead"));
        assertThatThrownBy(() -> reviews.send(actorOf(s.w().lead()), List.of(s.parent().id()), true, "  "))
                .isInstanceOf(WorkspaceException.class).satisfies(e -> assertThat(code(e)).isEqualTo("status.open.reason"));

        SubmitOutcome opened = reviews.send(actorOf(s.w().lead()), List.of(s.parent().id()), true, "known wording").get(0);

        assertThat(opened.result()).isEqualTo(SubmitResult.SENT_OPENED);
        assertThat(statusesOf(s)).containsOnly("IN_REVIEW");
        assertThat(jdbc.queryForList("SELECT listing_id FROM workspace_status_override WHERE client_id = ?", UUID.class, s.w().client())).containsExactly(s.child(2).id());
        // the reason holds for the approval too: the content is the one it was given for
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();
    }

    @Test
    void currentPolicySubmitsApprovesAndExportsWithoutACatalogWhenTheStoredReasonAllowsIt() {
        Set_ s = cleanSet(1);
        // The family fixture supplies a valid current input hash. Exercise the real review and export
        // services with the same stored reason the audit worker writes when no catalog is configured.
        jdbc.update("""
                UPDATE workspace_listing_audit SET trademark_reason = 'NOT_CONFIGURED',
                    trademark_ran = false, catalog_version = NULL, state = 'INCOMPLETE' WHERE account_id = ?
                """, s.shop().id());
        sent(s);
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();

        var whole = new FamilyExports.Options(FamilyExports.Scope.WHOLE, true, false, "", "", WorkspaceExports.Kind.BULK,
                WorkspaceExports.Medium.TXT, null, false, false, false, null);
        var seller = actorOf(s.w().seller());
        var plan = familyExports.plan(seller, List.of(s.parent().id()), whole);
        assertThat(plan.preview().untrademarked()).isEqualTo(2);
        familyExports.export(seller, List.of(s.parent().id()), whole, 2);
        assertThat(statusesOf(s)).containsOnly("EXPORTED");
    }

    @Test
    void aStoppedChildHoldsNothingBackAndIsNotApproved() {
        Set_ s = cleanSet(2);
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 1, state = 'ERROR' WHERE listing_id = ?", s.child(2).id());
        variations.stop(actorOf(s.w().seller()), s.parent().id(), List.of(s.child(2).id()), true);

        Round round = sent(s);
        approve(s.w().reviewer(), s);

        assertThat(round.rowsNew()).isEqualTo(2);
        assertThat(approvedHash(s.child(2))).isNull();
        assertThat(approvedHash(s.child(1))).isEqualTo(fresh(s.child(1)).contentHash());
        assertThat(statusesOf(s)).containsOnly("APPROVED");
        assertAligned(s.w());
    }

    /** Role by operation: what each person of the matrix of ADR-066 may do to a set of the seller. */
    @Test
    void whoMayDoWhatIsTheTable() {
        record Who(String name, Function<World, ConsoleAccount> person, boolean send, boolean decide, boolean comment, boolean takeBack) {
        }
        List<Who> table = List.of(
                //      who                    person               send   decide comment take back
                new Who("owner of the client", World::owner, true, true, true, true),
                new Who("lead", World::lead, true, true, true, true),
                new Who("seller responsible", World::seller, true, false, false, true),
                new Who("another seller", World::otherSeller, false, false, false, false),
                new Who("reviewer", World::reviewer, false, true, true, false),
                new Who("outsider", World::outsider, false, false, false, false));
        for (Who who : table) {
            Set_ s = cleanSet(1);
            ConsoleAccount person = who.person().apply(s.w());

            SubmitOutcome mine = reviews.send(actorOf(person), List.of(s.parent().id()), false, null).get(0);
            assertThat(mine.sent()).as(who.name() + " sends: " + mine.result()).isEqualTo(who.send());
            assertThat(statusesOf(s)).as(who.name()).containsOnly(who.send() ? "IN_REVIEW" : "DRAFT");
            if (!who.send()) {
                sent(s);
            }
            assertThat(allowed(() -> reviews.comment(actorOf(person), s.parent().id(), s.child(1).id(), "item_name", "Shorter title", null)))
                    .as(who.name() + " comments").isEqualTo(who.comment());
            assertThat(allowed(() -> reviews.withdraw(actorOf(person), s.parent().id()))).as(who.name() + " takes back").isEqualTo(who.takeBack());
            assertThat(statusesOf(s)).as(who.name()).containsOnly(who.takeBack() ? "DRAFT" : "IN_REVIEW");
            assertAligned(s.w());
        }
        // deciding is asked of a set that is nobody's own among these: the seller sends, the others decide
        for (Who who : table) {
            if (who.name().equals("seller responsible")) {
                continue;
            }
            Set_ s = cleanSet(1);
            ConsoleAccount person = who.person().apply(s.w());
            Round round = sent(s);
            Map<UUID, String> rows = seen(s);
            assertThat(allowed(() -> reviews.approve(actorOf(person), s.parent().id(), round.id(), rows, false, null))).as(who.name() + " approves")
                    .isEqualTo(who.decide());
            assertThat(statusesOf(s)).as(who.name()).containsOnly(who.decide() ? "APPROVED" : "IN_REVIEW");
            if (!who.decide()) {
                assertThat(allowed(() -> reviews.requestChanges(actorOf(person), s.parent().id(), round.id(), "x"))).as(who.name() + " sends back").isFalse();
                assertThat(waiting(s).id()).isEqualTo(round.id());
            }
        }
        // and the seller, who is neither reviewer nor lead, decides nothing about their own
        Set_ s = cleanSet(1);
        Round round = sent(s);
        assertThat(allowed(() -> reviews.approve(actorOf(s.w().seller()), s.parent().id(), round.id(), seen(s), false, null))).isFalse();
        assertThat(allowed(() -> reviews.requestChanges(actorOf(s.w().seller()), s.parent().id(), round.id(), "x"))).isFalse();
    }

    @Test
    void nobodyApprovesTheirOwnUnlessTheProjectAllowsIt() {
        Set_ s = cleanSet(1);
        // the lead sends the seller's set: it is the lead's own now, because they sent it
        assertThat(send(s.w().lead(), s).sent()).isTrue();
        assertThatThrownBy(() -> approve(s.w().lead(), s)).isInstanceOf(WorkspaceException.class).satisfies(e -> assertThat(code(e)).isEqualTo("review.self"));
        assertThat(statusesOf(s)).containsOnly("IN_REVIEW");
        assertThat(approvedHash(s.child(1))).isNull();

        projectStore.putSetting(s.w().client(), s.w().alpha().id(), ProjectSettings.find(ProjectSettings.REVIEW_SELF_APPROVE).orElseThrow(), "true", null);

        nextRequest();

        assertThat(approve(s.w().lead(), s).done()).isTrue();
        assertThat(statusesOf(s)).containsOnly("APPROVED");
    }

    @Test
    void anApprovalWritesTheHashOfEachSeenRowAndAChangeAfterItWaitsAlone() {
        Set_ s = cleanSet(2);
        approved(s);
        for (Listing row : s.family()) {
            assertThat(approvedHash(row)).as(row.sku()).isEqualTo(fresh(row).contentHash());
        }
        assertThat(statusesOf(s)).containsOnly("APPROVED");
        assertThat(notices(s.w().seller())).extracting(n -> n.get("kind")).containsExactly("APPROVED");
        java.sql.Timestamp parentApproved = jdbc.queryForObject("SELECT approved_at FROM workspace_listing WHERE id = ?", java.sql.Timestamp.class, s.parent().id());

        edit(s.w(), s.child(2), Map.of("item_name", "Plain mug, second thoughts"));
        cleanAgain(s.shop());

        // the status of the set stays; the row says it waits by its hash
        assertThat(statusesOf(s)).containsOnly("APPROVED");
        assertThat(seen(s)).containsOnlyKeys(s.child(2).id());
        Round second = sent(s);
        assertThat(second.rowsNew()).isZero();
        assertThat(second.rowsChanged()).isEqualTo(1);
        assertThat(second.fromStatus()).isEqualTo("APPROVED");
        assertThat(approve(s.w().reviewer(), s).rows()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT approved_at FROM workspace_listing WHERE id = ?", java.sql.Timestamp.class, s.parent().id())).isEqualTo(parentApproved);
        assertThat(approvedHash(s.child(2))).isEqualTo(fresh(s.child(2)).contentHash());
        assertThat(jdbc.queryForList("SELECT rows_approved FROM workspace_review WHERE client_id = ? ORDER BY submitted_at", Integer.class, s.w().client()))
                .containsExactly(3, 1);
        assertThat(send(s.w().seller(), s).result()).isEqualTo(SubmitResult.NOTHING);
        assertAligned(s.w());
    }

    @Test
    void anEditWhileTheSetWaitsTakesItBackTellsTheReviewersAndAnOldPageCannotApprove() {
        Set_ s = cleanSet(2);
        Round round = sent(s);
        Map<UUID, String> opened = seen(s);

        edit(s.w(), s.child(1), Map.of("item_name", "Changed while it waited"));

        assertThat(statusesOf(s)).containsOnly("DRAFT");
        assertThat(reviewStore.latest(s.w().client(), s.parent().id())).get().extracting(Round::outcome).isEqualTo(ReviewModels.Outcome.WITHDRAWN);
        assertThat(notices(s.w().reviewer())).extracting(n -> n.get("kind")).containsExactly("WITHDRAWN");
        assertThat(notices(s.w().lead())).extracting(n -> n.get("kind")).containsExactly("WITHDRAWN");
        assertThat(notices(s.w().seller())).isEmpty();
        assertThatThrownBy(() -> reviews.approve(actorOf(s.w().reviewer()), s.parent().id(), round.id(), opened, false, null)).isInstanceOf(ReviewService.Stale.class);
        assertThat(approvedHash(s.child(2))).isNull();
        assertAligned(s.w());
    }

    @Test
    void whatWasSeenMustBeWhatIsStoredOrNothingIsApproved() {
        Set_ s = cleanSet(2);
        Round round = sent(s);
        Map<UUID, String> stale = new LinkedHashMap<>(seen(s));
        stale.put(s.child(1).id(), "f".repeat(64));
        assertThatThrownBy(() -> reviews.approve(actorOf(s.w().reviewer()), s.parent().id(), round.id(), stale, false, null)).isInstanceOf(ReviewService.Stale.class);
        Map<UUID, String> missing = new LinkedHashMap<>(seen(s));
        missing.remove(s.child(2).id());
        assertThatThrownBy(() -> reviews.approve(actorOf(s.w().reviewer()), s.parent().id(), round.id(), missing, false, null)).isInstanceOf(ReviewService.Stale.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND approved_hash IS NOT NULL", Long.class, s.w().client())).isZero();
        assertThat(statusesOf(s)).containsOnly("IN_REVIEW");
    }

    @Test
    void aChildAddedAfterTheApprovalIsNotApprovedAndOnlyApprovedRowsLeave() {
        Set_ s = cleanSet(2);
        approved(s);
        examplePatterns(s.w());
        variations.create(actorOf(s.w().seller()), new FamilyVariations.Request(s.parent().id(), s.child(1).id(), "color_name", "Violet", "", Map.of()), 1);
        cleanAgain(s.shop());
        Listing added = listings.find(s.w().client(), jdbc.queryForObject("SELECT id FROM workspace_listing WHERE client_id = ? AND added_at IS NOT NULL", UUID.class,
                s.w().client())).orElseThrow();

        assertThat(statusesOf(s)).containsOnly("APPROVED");
        assertThat(approvedHash(added)).isNull();
        assertThat(seen(s)).containsOnlyKeys(added.id());
        assertAligned(s.w());

        FamilyExports.Options whole = new FamilyExports.Options(FamilyExports.Scope.WHOLE, true, false, "", "", WorkspaceExports.Kind.BULK,
                WorkspaceExports.Medium.TXT, null, false, false, false, null);
        FamilyExports.Plan plan = familyExports.plan(actorOf(s.w().seller()), List.of(s.parent().id()), whole);
        assertThat(plan.preview().held()).extracting(WorkspaceExports.Held::sku, WorkspaceExports.Held::why).containsExactly(tuple(added.sku(), "not_approved"));
        assertThat(plan.preview().exportable()).isEqualTo(3);
        familyExports.export(actorOf(s.w().seller()), List.of(s.parent().id()), whole, 3);

        assertThat(exportedHash(added)).isNull();
        for (Listing row : s.family()) {
            assertThat(exportedHash(row)).isEqualTo(fresh(row).contentHash());
        }
        assertThat(statusesOf(s)).containsOnly("EXPORTED");
        assertAligned(s.w());
    }

    @Test
    void aRowHeldBackWhileItsSetLeftForTheFirstTimeStaysToBeExported() {
        Set_ s = cleanSet(2);
        approved(s);
        edit(s.w(), s.child(1), Map.of("item_name", "Changed before the first file"));
        cleanAgain(s.shop());
        familyExports.export(actorOf(s.w().seller()), List.of(s.parent().id()), bulk(FamilyExports.Scope.WHOLE), 2);
        assertThat(exportedHash(s.child(1))).isNull();

        approved(s);

        // the set was posted without that row: it is new to the marketplace, on the screen of changes and in the file of only what is new or changed
        assertThat(familyChanges.pending(s.w().client(), null, null, null, 1, 50).items()).extracting(com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges.Pending::rootId, com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges.Pending::added)
                .containsExactly(tuple(s.parent().id(), 1));
        assertThat(familyExports.plan(actorOf(s.w().seller()), List.of(s.parent().id()), bulk(FamilyExports.Scope.CHANGED)).rows())
                .extracting(FamilyExports.Row::sku).contains(s.child(1).sku());
        // a row that went with the file is not
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND added_at IS NOT NULL", Long.class, s.w().client())).isEqualTo(1);
        assertAligned(s.w());
    }

    private static FamilyExports.Options bulk(FamilyExports.Scope scope) {
        return new FamilyExports.Options(scope, true, false, "", "", WorkspaceExports.Kind.BULK, WorkspaceExports.Medium.TXT, null, false, false, false, null);
    }

    private String exportedHash(Listing row) {
        return jdbc.queryForObject("SELECT exported_hash FROM workspace_listing WHERE id = ?", String.class, row.id());
    }

    @Test
    void sendingBackTakesACommentAndTheSellerAnswersAndSaysItIsFixed() {
        Set_ s = cleanSet(2);
        Round round = sent(s);
        assertThatThrownBy(() -> reviews.requestChanges(actorOf(s.w().reviewer()), s.parent().id(), round.id(), " "))
                .isInstanceOf(WorkspaceException.class).satisfies(e -> assertThat(code(e)).isEqualTo("review.comment.required"));
        assertThat(statusesOf(s)).containsOnly("IN_REVIEW");

        long version = fresh(s.child(1)).version();
        UUID comment = reviews.comment(actorOf(s.w().reviewer()), s.parent().id(), s.child(1).id(), "item_name", "Say the size", null);
        int comments = reviews.requestChanges(actorOf(s.w().reviewer()), s.parent().id(), round.id(), null);

        assertThat(comments).isEqualTo(1);
        assertThat(statusesOf(s)).containsOnly("CHANGES_REQUESTED");
        assertThat(jdbc.queryForMap("SELECT listing_id, column_key, listing_version, review_id, resolved_at FROM workspace_review_comment WHERE id = ?", comment))
                .containsEntry("listing_id", s.child(1).id()).containsEntry("column_key", "item_name").containsEntry("listing_version", version)
                .containsEntry("review_id", round.id()).containsEntry("resolved_at", null);
        assertThat(notices(s.w().seller())).extracting(n -> n.get("kind"), n -> n.get("comment_count")).containsExactly(tuple("CHANGES_REQUESTED", 1));
        assertThat(jdbc.queryForObject("SELECT comment_count FROM workspace_review WHERE id = ?", Integer.class, round.id())).isEqualTo(1);

        edit(s.w(), s.child(1), Map.of("item_name", "Plain mug Red S1, 11 oz"));
        cleanAgain(s.shop());
        assertThat(statusesOf(s)).as("a set that was sent back stays sent back while the seller works on it").containsOnly("CHANGES_REQUESTED");
        reviews.comment(actorOf(s.w().seller()), s.parent().id(), null, null, "Added the size", comment);
        reviews.resolve(actorOf(s.w().seller()), s.parent().id(), comment, true);
        assertThat(reviewStore.openComments(s.w().client(), s.parent().id())).isZero();
        Round second = sent(s);
        assertThat(second.fromStatus()).isEqualTo("CHANGES_REQUESTED");
        assertAligned(s.w());
    }

    @Test
    void aBulkApprovalTakesOnlyTheCleanSetsAsTheQueueShowedThem() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> clean = family(w, shop, "MUG-A", 1);
        List<Listing> warned = family(w, shop, "MUG-B", 1);
        List<Listing> commented = family(w, shop, "MUG-C", 1);
        List<Listing> moved = family(w, shop, "MUG-D", 1);
        cleanAgain(shop);
        jdbc.update("UPDATE workspace_listing_audit SET warning_count = 1, state = 'WARNING' WHERE listing_id = ?", warned.get(1).id());
        List<List<Listing>> inOrderSent = List.of(clean, warned, commented, moved);
        for (List<Listing> set : inOrderSent) {
            assertThat(reviews.send(actorOf(w.seller()), List.of(set.get(0).id()), false, null).get(0).sent()).isTrue();
        }
        // two sends can fall in one tick of the clock (about 15 ms on Windows), and the queue then orders them by id: the times are set apart here
        for (int i = 0; i < inOrderSent.size(); i++) {
            jdbc.update("UPDATE workspace_review SET submitted_at = submitted_at - make_interval(mins => ?) WHERE root_listing_id = ?",
                    inOrderSent.size() - i, inOrderSent.get(i).get(0).id());
        }
        reviews.comment(actorOf(w.reviewer()), commented.get(0).id(), null, null, "Look at this", null);

        List<QueueRow> queue = reviewStore.queue(w.client(), Set.of(w.alpha().id()), null, null, null, 0, 50).items();

        assertThat(queue).extracting(QueueRow::sku).containsExactly("MUG-A", "MUG-B", "MUG-C", "MUG-D");
        assertThat(queue).extracting(QueueRow::dirty).containsExactly(false, true, true, false);
        assertThat(queue.get(1).warnings()).isEqualTo(1);
        assertThat(queue.get(0).children()).isEqualTo(1);
        assertThat(queue.get(0).rowsNew()).isEqualTo(2);
        var unit = transitions.unitOf(fresh(clean.get(0))).orElseThrow();
        assertThat(queue.get(0).fingerprint()).as("the queue and the service name what was seen the same way").isEqualTo(ReviewModels.fingerprint(
                ReviewModels.Rows.of(unit.members(), reviewStore.states(w.client(), unit.members().stream().map(Listing::id).toList())).unapprovedHashes()));
        List<BulkItem> items = new ArrayList<>(queue.stream().map(r -> new BulkItem(r.rootId(), r.roundId(), r.fingerprint())).toList());
        items.set(3, new BulkItem(items.get(3).rootId(), items.get(3).roundId(), "0".repeat(32)));

        List<ReviewService.BulkOutcome> outcomes = reviews.approveClean(actorOf(w.reviewer()), items);

        assertThat(outcomes).extracting(ReviewService.BulkOutcome::result)
                .containsExactly(BulkResult.APPROVED, BulkResult.NOT_CLEAN, BulkResult.NOT_CLEAN, BulkResult.CHANGED);
        assertThat(jdbc.queryForList("SELECT sku FROM workspace_listing WHERE client_id = ? AND parent_sku IS NULL AND status = 'APPROVED'", String.class, w.client()))
                .containsExactly("MUG-A");
        assertThat(jdbc.queryForObject("SELECT bulk FROM workspace_review WHERE root_listing_id = ?", Boolean.class, clean.get(0).id())).isTrue();
        assertAligned(w);
    }

    @Test
    void theNextSetGoesRoundTheWholeQueueEvenForSetsSentAtOneTime() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<List<Listing>> sets = List.of(family(w, shop, "MUG-A", 1), family(w, shop, "MUG-B", 1), family(w, shop, "MUG-C", 1));
        cleanAgain(shop);
        sets.forEach(set -> assertThat(reviews.send(actorOf(w.seller()), List.of(set.get(0).id()), false, null).get(0).sent()).isTrue());
        // one statement, one time for every row: what a clock that ticks every 15 ms can give
        jdbc.update("UPDATE workspace_review SET submitted_at = now() WHERE client_id = ?", w.client());
        List<UUID> inOrder = jdbc.queryForList("SELECT root_listing_id FROM workspace_review WHERE client_id = ? ORDER BY submitted_at, id", UUID.class, w.client());

        for (int i = 0; i < inOrder.size(); i++) {
            Round here = reviewStore.pending(w.client(), inOrder.get(i)).orElseThrow();
            assertThat(reviewStore.next(w.client(), Set.of(w.alpha().id()), inOrder.get(i), here)).contains(inOrder.get((i + 1) % inOrder.size()));
        }
    }

    @Test
    void theQueueIsOfTheProjectsAskedForAndOfTheClient() {
        Set_ s = cleanSet(1);
        sent(s);
        assertThat(reviewStore.queue(s.w().client(), Set.of(s.w().beta().id()), null, null, null, 0, 50).items()).isEmpty();
        assertThat(reviewStore.queue(s.w().client(), Set.of(), null, null, null, 0, 50).total()).isZero();
        assertThat(reviewStore.queue(s.w().client(), Set.of(s.w().alpha().id()), s.shop().id(), s.w().brand().id(), s.w().seller().getId(), 0, 50).items())
                .extracting(QueueRow::sku).containsExactly("MUG-P");
        assertThat(reviewStore.queue(UUID.randomUUID(), Set.of(s.w().alpha().id()), null, null, null, 0, 50).items()).isEmpty();
    }

    @Test
    void theFlowOfBeforeCannotMakeAReviewedListingReady() {
        Set_ s = cleanSet(1);
        assertThatThrownBy(() -> families.markReady(actorOf(s.w().seller()), s.parent().id(), false, null)).isInstanceOf(WorkspaceException.class)
                .satisfies(e -> assertThat(code(e)).isEqualTo("review.required"));
        assertThat(statuses.markReady(actorOf(s.w().seller()), List.of(s.parent().id(), s.child(1).id()), false, null))
                .extracting(ListingStatusService.Outcome::result).containsOnly(ListingStatusService.Result.REVIEW);
        assertThat(statusesOf(s)).containsOnly("DRAFT");
    }

    @Test
    void anImportKeepsASetOfOneStatusAndNeverSaysARowWasApproved() {
        Set_ s = cleanSet(1);
        approved(s);
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(parent("MUG-P"));
        rows.add(child("MUG-P-01", "MUG-P", "Red", "S1"));
        rows.add(child("MUG-P-02", "MUG-P", "Pink", "S1"));
        importRows(s.w(), s.shop(), rows);

        assertThat(statusesOf(s)).containsOnly("APPROVED");
        assertThat(jdbc.queryForObject("SELECT approved_hash FROM workspace_listing WHERE client_id = ? AND sku = 'MUG-P-02'", String.class, s.w().client())).isNull();
        assertAligned(s.w());
    }

    @Test
    void aFamilySaveWhileTheSetWaitsTakesItBackAndWritesEveryRow() {
        Set_ s = cleanSet(2);
        sent(s);
        List<RowInput> inputs = new ArrayList<>();
        for (Listing row : s.family()) {
            Listing now = fresh(row);
            Map<String, String> typed = new LinkedHashMap<>(now.data());
            typed.put("product_description", "Another description for " + now.sku());
            inputs.add(new RowInput(now.id(), now.version(), typed));
        }

        families.save(actorOf(s.w().seller()), s.parent().id(), inputs);

        assertThat(statusesOf(s)).containsOnly("DRAFT");
        assertThat(s.family()).allSatisfy(row -> assertThat(fresh(row).data().get("product_description")).startsWith("Another description"));
        assertThat(reviewStore.pending(s.w().client(), s.parent().id())).isEmpty();
        assertAligned(s.w());
    }

    @Test
    void sayingASetIsOnSaleMovesTheWholeSetAndBackToADraftTakesItBack() {
        Set_ s = cleanSet(1);
        approved(s);
        jdbc.update("UPDATE workspace_listing SET status = 'EXPORTED' WHERE client_id = ? AND status = 'APPROVED'", s.w().client());

        assertThat(workspaceExports.markLive(actorOf(s.w().seller()), s.child(1).id())).isTrue();

        assertThat(statusesOf(s)).containsOnly("LIVE");
        assertThat(statuses.markDraft(actorOf(s.w().seller()), s.child(1).id())).isTrue();
        assertThat(statusesOf(s)).containsOnly("DRAFT");
        assertAligned(s.w());
    }

    @Test
    void switchingTheReviewOffLeavesNothingInAStatusOfTheReview() {
        Set_ s = cleanSet(1);
        sent(s);

        projects.putSetting(actorOf(s.w().owner()), s.w().alpha().id(), ProjectSettings.REVIEW_REQUIRED, "false");

        assertThat(statusesOf(s)).containsOnly("DRAFT");
        assertThat(reviewStore.pending(s.w().client(), s.parent().id())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND status IN ('IN_REVIEW', 'CHANGES_REQUESTED', 'APPROVED')",
                Long.class, s.w().client())).isZero();
        // and the flow of before is back
        nextRequest();
        assertThat(families.markReady(actorOf(s.w().seller()), s.parent().id(), false, null).moved()).isTrue();
        assertThat(statusesOf(s)).containsOnly("READY_TO_EXPORT");
    }

    @Test
    void commentsAndSentencesBelongToTheirProjectAndOnlyALeadOrAnOwnerChangesASentence() {
        Set_ s = cleanSet(1);
        sent(s);
        UUID sentence = reviews.addSentence(actorOf(s.w().reviewer()), s.w().alpha().id(), "Name the size in the title");
        assertThatThrownBy(() -> reviews.addSentence(actorOf(s.w().seller()), s.w().alpha().id(), "x")).isInstanceOf(WorkspaceException.class);
        assertThatThrownBy(() -> reviews.changeSentence(actorOf(s.w().reviewer()), sentence, "y")).isInstanceOf(WorkspaceException.class);
        assertThatThrownBy(() -> reviews.removeSentence(actorOf(s.w().outsider()), sentence)).isInstanceOf(WorkspaceException.class);
        reviews.changeSentence(actorOf(s.w().lead()), sentence, "Name the size first");
        assertThat(reviewStore.templates(s.w().client(), s.w().alpha().id())).extracting(ReviewModels.Template::body).containsExactly("Name the size first");
        assertThat(reviewStore.templates(s.w().client(), s.w().beta().id())).isEmpty();
        reviews.removeSentence(actorOf(s.w().owner()), sentence);
        assertThat(reviewStore.templates(s.w().client(), s.w().alpha().id())).isEmpty();
        // a comment names a row of the set and a column of it, or nothing
        assertThatThrownBy(() -> reviews.comment(actorOf(s.w().reviewer()), s.parent().id(), UUID.randomUUID(), "item_name", "x", null))
                .isInstanceOf(WorkspaceException.class);
        assertThatThrownBy(() -> reviews.comment(actorOf(s.w().reviewer()), s.parent().id(), s.child(1).id(), "no_such_column", "x", null))
                .isInstanceOf(WorkspaceException.class);
        assertThatThrownBy(() -> reviews.comment(actorOf(s.w().reviewer()), s.parent().id(), null, "item_name", "x", null)).isInstanceOf(WorkspaceException.class);
        assertThatThrownBy(() -> reviews.comment(actorOf(s.w().reviewer()), s.parent().id(), null, null, "x".repeat(2001), null)).isInstanceOf(WorkspaceException.class);
    }
}
