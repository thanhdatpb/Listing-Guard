package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Round;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Rows;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.SubmitOutcome;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.SubmitResult;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewStore;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * What the tests of the review (ADR-072) share: the families with the variations on, in projects that ask for a review, and the checks of the database after each
 * step. Every client, SKU, comment and address is synthetic.
 */
abstract class ReviewBase extends VariationsBase {

    @Autowired
    protected ReviewService reviews;
    @Autowired
    protected ReviewStore reviewStore;
    @Autowired
    protected ReviewTransitions transitions;
    @Autowired
    protected ListingStatusService statuses;
    @Autowired
    protected WorkspaceExports workspaceExports;
    @Autowired
    protected FamilyExports familyExports;

    @Override
    protected boolean reviewAsked() {
        return true;
    }

    /** A world with a set of {@code children} children whose results are all clean, ready to be sent. */
    protected record Set_(World w, SellerAccount shop, List<Listing> family) {

        Listing parent() {
            return family.get(0);
        }

        Listing child(int n) {
            return family.get(n);
        }
    }

    protected Set_ cleanSet(int children) {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", children);
        cleanAgain(shop);
        return new Set_(w, shop, family);
    }

    protected SubmitOutcome send(ConsoleAccount who, Set_ s) {
        return reviews.send(actorOf(who), List.of(s.parent().id()), false, null).get(0);
    }

    /** Sends the set as its seller and fails the test when it does not go. */
    protected Round sent(Set_ s) {
        SubmitOutcome outcome = send(s.w().seller(), s);
        assertThat(outcome.result()).as("%s", outcome.blockers()).isEqualTo(SubmitResult.SENT);
        return waiting(s);
    }

    protected Round waiting(Set_ s) {
        return reviewStore.pending(s.w().client(), s.parent().id()).orElseThrow();
    }

    /** What a reviewer who opens the page now would see: the content hash of each row to approve. */
    protected Map<UUID, String> seen(Set_ s) {
        var unit = transitions.unitOf(fresh(s.parent())).orElseThrow();
        return Rows.of(unit.members(), reviewStore.states(s.w().client(), unit.members().stream().map(Listing::id).toList())).unapprovedHashes();
    }

    protected ReviewService.Approval approve(ConsoleAccount who, Set_ s) {
        return reviews.approve(actorOf(who), s.parent().id(), waiting(s).id(), seen(s), false, null);
    }

    /** Sent by the seller and approved by the reviewer. */
    protected void approved(Set_ s) {
        sent(s);
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();
    }

    /** The status of every listing of the set, by SKU, as the database has it. */
    protected List<String> statusesOf(Set_ s) {
        return jdbc.queryForList("SELECT status FROM workspace_listing WHERE client_id = ? AND account_id = ? AND deleted_at IS NULL ORDER BY sku", String.class,
                s.w().client(), s.shop().id());
    }

    /**
     * What a person holds in the projects is read once for a request, and the servlet test support keeps one request for a whole test method: a setting a test changes
     * is read again only in a new one, as the next request of a person would read it.
     */
    protected void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    /** One source of truth: no member of any set of the client has another status than its parent row. */
    protected void assertAligned(World w) {
        assertThat(jdbc.queryForList("SELECT c.sku, c.status, p.status AS parent_status FROM workspace_listing c JOIN workspace_listing p ON p.client_id = c.client_id "
                + "AND p.account_id = c.account_id AND p.sku = c.parent_sku AND p.deleted_at IS NULL WHERE c.client_id = ? AND c.deleted_at IS NULL AND c.status <> p.status",
                w.client())).as("every child has the status of its parent").isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing l WHERE l.client_id = ? AND l.deleted_at IS NULL AND l.parent_sku IS NULL AND "
                + "(l.status = 'IN_REVIEW') <> EXISTS (SELECT 1 FROM workspace_review r WHERE r.root_listing_id = l.id AND r.outcome = 'PENDING')", Long.class, w.client()))
                .as("a set waits exactly when it has a round that waits").isZero();
    }

    protected String approvedHash(Listing listing) {
        return jdbc.queryForObject("SELECT approved_hash FROM workspace_listing WHERE id = ?", String.class, listing.id());
    }

    protected List<Map<String, Object>> notices(ConsoleAccount who) {
        return jdbc.queryForList("SELECT kind, row_count, comment_count, actor_id, emailed_at, read_at FROM workspace_notification WHERE recipient_id = ? ORDER BY id",
                who.getId());
    }
}
