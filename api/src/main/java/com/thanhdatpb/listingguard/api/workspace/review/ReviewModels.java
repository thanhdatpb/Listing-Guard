package com.thanhdatpb.listingguard.api.workspace.review;

import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** The records of the review workflow (ADR-072). */
public final class ReviewModels {

    private ReviewModels() {
    }

    /** How a round of review ended, or that it has not. Each equals a value of {@code ck_workspace_review_outcome} (V69). */
    public enum Outcome {
        PENDING, APPROVED, CHANGES_REQUESTED, WITHDRAWN
    }

    /** What a person is told of. Each equals a value of {@code ck_workspace_notification_kind} (V69). */
    public enum NoticeKind {
        APPROVED, CHANGES_REQUESTED, WITHDRAWN
    }

    /**
     * The unit of a review: an Amazon family (the parent row and the children that name its SKU), or a listing that stands alone (an Etsy listing, an Amazon listing
     * without a parent and without children). {@code root} is the row whose status is the unit's, null for the children of a parent that is missing: they cannot be sent.
     */
    public record Unit(UUID accountId, String key, Listing root, List<Listing> members) {

        public Unit {
            members = List.copyOf(members);
        }

        public boolean orphan() {
            return root == null;
        }

        /** A set with a parent and children, whose changes of status are kept as saves of the family. */
        public boolean family() {
            return members.size() > 1;
        }

        /** The listing the unit is named by: the parent, the listing itself, or for an orphan the first child. */
        public UUID rootId() {
            return root != null ? root.id() : members.get(0).id();
        }

        public Listing member(UUID id) {
            return members.stream().filter(m -> m.id().equals(id)).findFirst().orElse(null);
        }
    }

    /** What the review keeps of one row: what it was approved with, and when it was added to a set or stopped (ADR-070). */
    public record RowState(UUID id, String approvedHash, Instant approvedAt, UUID approvedBy, Instant addedAt, Instant discontinuedAt) {

        public static RowState none(UUID id) {
            return new RowState(id, null, null, null, null, null);
        }

        public boolean stopped() {
            return discontinuedAt != null;
        }
    }

    /** The rows of a unit as the review sees them: the ones nobody approved as they are now (never approved, or changed since), and the others. A stopped row is in neither. */
    public record Rows(List<Listing> fresh, List<Listing> changed, List<Listing> approved, List<Listing> stopped) {

        public Rows {
            fresh = List.copyOf(fresh);
            changed = List.copyOf(changed);
            approved = List.copyOf(approved);
            stopped = List.copyOf(stopped);
        }

        public static Rows of(List<Listing> members, Map<UUID, RowState> states) {
            List<Listing> fresh = new ArrayList<>();
            List<Listing> changed = new ArrayList<>();
            List<Listing> approved = new ArrayList<>();
            List<Listing> stopped = new ArrayList<>();
            for (Listing member : members) {
                RowState state = states.getOrDefault(member.id(), RowState.none(member.id()));
                if (state.stopped()) {
                    stopped.add(member);
                } else if (state.approvedHash() == null) {
                    fresh.add(member);
                } else if (!state.approvedHash().equals(member.contentHash())) {
                    changed.add(member);
                } else {
                    approved.add(member);
                }
            }
            return new Rows(fresh, changed, approved, stopped);
        }

        /** The rows that wait for an approval, new ones first. */
        public List<Listing> unapproved() {
            List<Listing> all = new ArrayList<>(fresh);
            all.addAll(changed);
            return all;
        }

        /** The content hash of each unapproved row, by id: what a reviewer saw, and what an approval is of. */
        public Map<UUID, String> unapprovedHashes() {
            Map<UUID, String> hashes = new java.util.LinkedHashMap<>();
            unapproved().forEach(l -> hashes.put(l.id(), l.contentHash()));
            return hashes;
        }
    }

    /**
     * A short form of what a reviewer saw: the MD5 of {@code id:content_hash} of the unapproved rows, in the order of their ids, joined by commas. The queue computes
     * the same in one statement, so a bulk approval can tell that a set changed after the page was made. It only detects a change; nothing rests on it being secret.
     */
    public static String fingerprint(Map<UUID, String> hashes) {
        TreeMap<String, String> sorted = new TreeMap<>();
        hashes.forEach((id, hash) -> sorted.put(id.toString(), hash));
        StringBuilder text = new StringBuilder();
        sorted.forEach((id, hash) -> text.append(text.isEmpty() ? "" : ",").append(id).append(':').append(hash));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(text.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One time a unit was sent to review. */
    public record Round(UUID id, UUID projectId, UUID accountId, UUID rootListingId, String fromStatus, UUID submittedBy, Instant submittedAt, int rowsNew,
                        int rowsChanged, Outcome outcome, UUID decidedBy, Instant decidedAt, int rowsApproved, int comments, boolean bulk) {
    }

    /** A comment, or an answer to one ({@code replyTo}). {@code listingId} and {@code columnKey} say which row and cell it is about; both null: the whole set. */
    public record Comment(UUID id, UUID projectId, UUID rootListingId, UUID listingId, String columnKey, UUID reviewId, UUID replyTo, UUID authorId, String body,
                          Long listingVersion, Instant createdAt, Instant resolvedAt, UUID resolvedBy) {

        public boolean open() {
            return replyTo == null && resolvedAt == null;
        }
    }

    /** A sentence a project's reviewers keep. */
    public record Template(UUID id, UUID projectId, String body, UUID createdBy, Instant createdAt) {
    }

    /** A line of the queue: a unit that waits, and what is in it. {@code dirty}: some unapproved row has a finding, no result, or the set has an open comment. */
    public record QueueRow(UUID roundId, UUID projectId, UUID rootId, String sku, String title, UUID accountId, String accountName, Marketplace marketplace,
                           String brand, UUID ownerId, UUID submittedBy, Instant submittedAt, int children, int rowsNew, int rowsChanged, int errors, int warnings,
                           boolean dirty, int openComments, String fingerprint) {
    }

    /** What a person is told of, in the Console. */
    public record Notice(long id, UUID projectId, UUID rootListingId, String sku, String accountName, NoticeKind kind, UUID actorId, int rows, int comments,
                         Instant createdAt, Instant readAt) {
    }

    /** What a person chose about the e-mails of the review. */
    public record Preference(boolean email, boolean dailyDigest) {

        public static Preference defaults() {
            return new Preference(true, false);
        }
    }

    /** The rows of a unit the list and the screen of changes show: how many are approved as they are, and how many are not. */
    public record UnitCounts(int approved, int unapproved) {
    }

    /** A row of a unit the gate holds back. */
    public record Blocker(UUID listingId, String sku, ListingStatusService.Verdict verdict) {
    }
}
