package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.FamilyHooks;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The status of a family is the parent's, and the members follow it (ADR-069 §1): the one implementation of {@link FamilyHooks}. It reads and writes only the
 * listings of the family through {@link WorkspaceListings}, so the editor and the status service can ask it without a circle.
 */
@Component
@FamiliesEnabled
public class FamilyFollower implements FamilyHooks {

    private static final Logger log = LoggerFactory.getLogger(FamilyFollower.class);

    private final WorkspaceListings listings;

    public FamilyFollower(WorkspaceListings listings) {
        this.listings = listings;
    }

    @Override
    public boolean memberOf(Listing listing) {
        // a child names its parent; a parent is named by its children (its role says so only until a child is added or taken away, so it is asked, not read)
        return listing.parentSku() != null || listings.familyKeyOf(listing.clientId(), listing.id()).isPresent();
    }

    @Override
    public int followDraft(Actor actor, Listing listing, boolean all, UUID familySaveId) {
        String key = listing.parentSku() != null ? listing.parentSku() : listings.familyKeyOf(listing.clientId(), listing.id()).orElse(null);
        if (key == null) {
            return 0;
        }
        int changed = 0;
        for (Listing member : listings.familyMembers(listing.clientId(), listing.accountId(), key)) {
            boolean follows = !member.id().equals(listing.id())
                    && (all ? member.status() != ListingStatus.DRAFT : member.status() == ListingStatus.READY_TO_EXPORT);
            if (follows) {
                if (!listings.changeStatus(listing.clientId(), member.id(), ListingStatus.DRAFT, member.version(), actor.accountId(), familySaveId)) {
                    throw new ListingEditor.VersionConflict(member);
                }
                changed++;
            }
        }
        if (changed > 0) {
            log.info("Family {} of account {} of client {}: {} member(s) went back to a draft with listing {}", key, listing.accountId(), listing.clientId(), changed,
                    listing.id());
        }
        return changed;
    }
}
