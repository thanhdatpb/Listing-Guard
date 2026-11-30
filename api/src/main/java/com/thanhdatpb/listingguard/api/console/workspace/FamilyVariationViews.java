package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges.RowChange;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * What the page of a family shows of ADR-070: which rows are new, changed or stopped since the last export, how many rows that makes (the "3 children not exported yet" at
 * the head), what the person may do with them (add children, stop a child, export by scope), and the SKUs that do not fit the pattern of the project (an information, never
 * a stop). Read once for the page: the marks of the members in one statement, the patterns of the project come with the grants of the request.
 */
@Component
@VariationsEnabled
class FamilyVariationViews {

    /**
     * @param change     {@code new}, {@code changed} or {@code stopped} by listing id; a row with nothing pending is absent
     * @param stoppedAll the ids of the members that are stopped (pending or not), for the chip and for "take the stop back"
     * @param offPattern the SKUs that the pattern of the project could not have made
     * @param exported   whether any member was exported before: only then are the new children "new" for the marketplace
     */
    record View(Map<UUID, String> change, Set<UUID> stoppedAll, int added, int changed, int stopped, boolean exported, boolean parentPending, boolean canAdd, boolean canStop, boolean canExport,
                List<String> offPattern, Set<UUID> offIds, String changesHref) {

        public int total() {
            return added + changed + stopped;
        }

        public boolean hasChanges() {
            return exported && total() > 0;
        }
    }

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final FamilyVariations variations;
    private final SkuPatterns patterns;

    FamilyVariationViews(WorkspaceAccess access, WorkspaceListings listings, FamilyVariations variations, SkuPatterns patterns) {
        this.access = access;
        this.listings = listings;
        this.variations = variations;
        this.patterns = patterns;
    }

    /** The marks of the members, one statement; the page reads them first and hands them to the part that needs them too. */
    Map<UUID, Marks> marks(Actor actor, Family family) {
        return listings.marks(actor.clientId(), family.members().stream().map(Listing::id).toList());
    }

    View build(Actor actor, Family family, SellerAccount account, Map<UUID, Marks> marks) {
        boolean exported = family.members().stream().anyMatch(m -> FamilyChanges.exportedBefore(marks.get(m.id())));
        Map<UUID, String> change = new HashMap<>();
        Set<UUID> stoppedAll = new LinkedHashSet<>();
        int added = 0;
        int changed = 0;
        int stopped = 0;
        for (Listing member : family.members()) {
            Marks mark = marks.get(member.id());
            if (mark != null && mark.discontinuedAt() != null) {
                stoppedAll.add(member.id());
            }
            RowChange row = FamilyChanges.classify(mark);
            if (row == null || row == RowChange.NEW && !exported) {
                continue;
            }
            change.put(member.id(), row.name().toLowerCase(java.util.Locale.ROOT));
            switch (row) {
                case NEW -> added++;
                case CHANGED -> changed++;
                case STOPPED -> stopped++;
            }
        }
        boolean mayEdit = !family.orphan() && access.canEdit(actor, family.accountId(), family.parent().ownerAccountId());
        List<String> off = new ArrayList<>();
        Set<UUID> offIds = new LinkedHashSet<>();
        // the patterns and the code of the brand come with the grants of the request: no statement of their own, and none for each row (the variations need the projects)
        var rules = access.projects();
        SkuPatterns.Patterns known = patterns.patterns(rules.storedSettings(actor, account.projectId()), account.projectId());
        if (known.any()) {
            String brand = rules.brandCode(actor, account.brandId()).orElse(null);
            for (Listing member : family.members()) {
                if (!SkuPatterns.fits(brand, member, known)) {
                    off.add(member.sku());
                    offIds.add(member.id());
                }
            }
        }
        return new View(Map.copyOf(change), Set.copyOf(stoppedAll), added, changed, stopped, exported, !family.orphan() && change.containsKey(family.parent().id()),
                !family.orphan() && variations.mayAdd(actor, family),
                mayEdit && !family.children().isEmpty(), !family.orphan() && access.can(actor, Operation.EXPORT, account.id(), family.parent().ownerAccountId()),
                List.copyOf(off), Set.copyOf(offIds), "/console/workspace/changes?account=" + account.id());
    }
}
