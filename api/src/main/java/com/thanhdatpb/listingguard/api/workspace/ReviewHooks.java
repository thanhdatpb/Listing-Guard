package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * What the editor, the status service, the import and the export ask of the review (ADR-072) without knowing it: whether a listing's project asks for a review, what
 * was approved, and the statuses that follow a change or an export. The one implementation is the only code that writes a status while a review is asked for. It exists
 * only while the projects, the families and the listing page are on; without it, and for a project whose {@code review.required} is false, none of the callers does
 * anything it did not do before. Every method but the two questions is called inside the caller's transaction, under the lock of the account.
 */
public interface ReviewHooks {

    /** Whether the listings of this seller account go to a review before they are exported. */
    boolean required(Actor actor, UUID accountId);

    /** The content hash each of these listings was approved with, by id; a listing that was never approved is absent. */
    Map<UUID, String> approvedHashes(UUID clientId, Collection<UUID> listingIds);

    /**
     * The set (or the listing that stands alone) that {@code member} is in is taken back if it waits for a reviewer: every member goes to a draft and the reviewers are
     * told. Called before several rows of a set are written, because the move changes their versions.
     *
     * @return whether it was waiting
     */
    boolean withdraw(Actor actor, Listing member, UUID familySaveId);

    /**
     * Rows were written, added or stopped: the sets they were in and are in now are taken back if they wait, and their members follow the status of their parent row, so
     * a set is never half of one status. {@code rows} are the states before and after; only the account, the SKU and the parent SKU are read of them.
     */
    void changed(Actor actor, Collection<Listing> rows);

    /** Approved rows left in a file or a text: a set that was approved is exported now, as a whole. */
    void exported(Actor actor, Collection<Listing> rows);

    /** A person says the marketplace has the listing: its set (approved or exported) is live, as a whole. */
    void live(Actor actor, Listing listing);

    /** A person sends the set of the listing back to a draft (taking it back from the review when it waits). Returns how many listings moved. */
    int toDraft(Actor actor, Listing listing);
}
