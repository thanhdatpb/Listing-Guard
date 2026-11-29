package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import java.util.UUID;

/**
 * What the editor and the status service ask of the Amazon product families (ADR-069) without knowing them: whether a listing is a member of a family, and a
 * family following a member that went back to a draft. The one implementation exists only while {@code listing-guard.workspace.families.enabled} is true; without
 * it neither asks anything and both behave as they did before the families.
 */
public interface FamilyHooks {

    /** Whether the listing is a member of a family of its Amazon account: a child, or a parent that has children. */
    boolean memberOf(Listing listing);

    /**
     * The members of the family of a listing that went back to a draft (or whose content changed while it was ready) follow it, so a family is never half ready.
     * With {@code all} every member that is not a draft goes back (a person sent a member of an exported or live family back to a draft); without it only the
     * members that are "ready to export" do (a member was edited: what was approved is not what is there now). The caller holds the lock of the account and a
     * transaction; each member's history says it is a STATUS change.
     *
     * @return how many members were changed
     */
    int followDraft(Actor actor, Listing listing, boolean all, UUID familySaveId);
}
