package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The records of the Amazon product families (ADR-069). */
public final class FamilyModels {

    private FamilyModels() {
    }

    /**
     * A family of an Amazon account: the parent (null when no live listing has the parent SKU: the children are orphans) and its children by SKU. The parent is the
     * family's status and responsible person; the page of the family hangs on {@link #rootId()}.
     */
    public record Family(UUID accountId, String parentSku, Listing parent, List<Listing> children) {

        public Family {
            children = List.copyOf(children);
        }

        public boolean orphan() {
            return parent == null;
        }

        /** The parent first, then the children. */
        public List<Listing> members() {
            List<Listing> members = new ArrayList<>();
            if (parent != null) {
                members.add(parent);
            }
            members.addAll(children);
            return members;
        }

        /** The listing the address of the family names: the parent, or the first child by SKU when the parent is missing. */
        public UUID rootId() {
            return parent != null ? parent.id() : children.get(0).id();
        }
    }

    /** What a person typed into the row of one listing, with the version of the listing the page was made from. */
    public record RowInput(UUID listingId, long version, Map<String, String> typed) {
    }

    /** What a save of a family did. {@code saveId} is null when nothing was written. */
    public record SaveResult(UUID saveId, int changed, int unchanged, boolean revertedToDraft) {
    }

    /** One column of a row that two people changed: what it was when the page was opened, what the person typed, what is stored now. */
    public record CellConflict(String key, String header, String base, String yours, String theirs, boolean yoursChanged, boolean theirsChanged) {
    }

    public record RowConflict(UUID listingId, String sku, List<CellConflict> cells) {
    }

    /** Somebody saved listings of the family after the page was opened; nothing was written. */
    public static final class FamilyConflict extends RuntimeException {

        private final transient List<RowConflict> rows;

        public FamilyConflict(List<RowConflict> rows) {
            super("family conflict");
            this.rows = List.copyOf(rows);
        }

        public List<RowConflict> rows() {
            return rows;
        }
    }

    /** One listing of the family cannot be saved with what was typed (a cell too long, a parent that is missing); nothing was written. {@code code} is a workspace error code. */
    public static final class RowFailure extends RuntimeException {

        private final UUID listingId;
        private final String sku;
        private final String code;

        public RowFailure(UUID listingId, String sku, String code) {
            super(code);
            this.listingId = listingId;
            this.sku = sku;
            this.code = code;
        }

        public UUID listingId() {
            return listingId;
        }

        public String sku() {
            return sku;
        }

        public String code() {
            return code;
        }
    }

    /** What stops a family from going to "ready to export": the member and what holds it back. */
    public record Blocker(UUID listingId, String sku, ListingStatusService.Verdict verdict) {
    }

    /** The answer of "ready to export" for a family: moved, or held back by these members (nothing was written then). */
    public record StatusResult(boolean moved, boolean opened, List<Blocker> blockers) {
    }

    /** The family could not be moved as a whole (a member changed meanwhile, or a person may not change one of them); nothing was written. */
    public static final class StatusAborted extends RuntimeException {

        private final transient List<ListingStatusService.Outcome> outcomes;

        public StatusAborted(List<ListingStatusService.Outcome> outcomes) {
            super("family status");
            this.outcomes = List.copyOf(outcomes);
        }

        public List<ListingStatusService.Outcome> outcomes() {
            return outcomes;
        }
    }

    /** A line of the history of a family: one save, or one change of its status or person responsible. */
    public record Save(UUID id, String kind, String detail, UUID savedBy, Instant savedAt, int changed, int unchanged) {
    }

    /** A history entry that belongs to a save: which listing, at which version, and who. */
    public record SavedListing(UUID listingId, String sku, long version, String kind) {
    }
}
