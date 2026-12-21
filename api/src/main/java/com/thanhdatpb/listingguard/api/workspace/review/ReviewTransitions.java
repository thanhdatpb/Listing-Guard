package com.thanhdatpb.listingguard.api.workspace.review;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ReviewHooks;
import com.thanhdatpb.listingguard.api.workspace.StrictTrademarkVerification;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.WorkspaceFamilies;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.NoticeKind;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Outcome;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Round;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.RowState;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Unit;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one place that writes a status while a review is asked for (ADR-072 §2). A status is the one of the root row of a unit (the parent of a family, or a listing
 * on its own), and every move writes all the members in the caller's transaction, one STATUS entry of history each with the person who made it, and for a family one
 * save of kind STATUS. A unit that waits has exactly one round that waits, and a move away from "waiting" ends it. It reads and writes only listings, the saves of
 * the families and the tables of the review, so the editor, the import and the export can call it without a circle. The log carries ids and counts only.
 */
@Component
@ReviewEnabled
public class ReviewTransitions implements ReviewHooks {

    private static final Logger log = LoggerFactory.getLogger(ReviewTransitions.class);

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final WorkspaceFamilies families;
    private final ReviewStore store;
    private final ProjectStore projects;
    private final ConsoleAccountRepository people;
    private final StrictTrademarkVerification verification;

    public ReviewTransitions(WorkspaceAccess access, WorkspaceListings listings, WorkspaceFamilies families, ReviewStore store, ProjectStore projects,
                             ConsoleAccountRepository people, StrictTrademarkVerification verification) {
        this.access = access;
        this.listings = listings;
        this.families = families;
        this.store = store;
        this.projects = projects;
        this.people = people;
        this.verification = verification;
    }

    // ------------------------------------------------------------------ the setting

    /** Whether a project with these stored settings asks for a review: it does unless it says no. */
    public static boolean requiredBy(Map<String, String> stored) {
        return !"false".equals(stored.get(ProjectSettings.REVIEW_REQUIRED));
    }

    @Override
    public boolean required(Actor actor, UUID accountId) {
        var rules = access.projects();
        if (rules == null) {
            return false;
        }
        UUID project = rules.projectOfAccount(actor, accountId);
        return project != null && requiredBy(rules.storedSettings(actor, project));
    }

    @Override
    public Map<UUID, String> approvedHashes(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, String> found = new LinkedHashMap<>();
        store.states(clientId, listingIds).values().stream().filter(s -> s.approvedHash() != null).forEach(s -> found.put(s.id(), s.approvedHash()));
        return found;
    }

    // ------------------------------------------------------------------ units

    /** The unit a listing is in, as stored now; empty when the listing is gone and nothing names its SKU as parent. */
    public Optional<Unit> unitOf(Listing listing) {
        String key = listing.parentSku() != null && !listing.parentSku().isBlank() ? listing.parentSku() : listing.sku();
        List<Listing> members = listings.familyMembers(listing.clientId(), listing.accountId(), key);
        if (members.isEmpty()) {
            // not an Amazon listing: a listing is its own unit
            return listings.find(listing.clientId(), listing.id()).map(own -> new Unit(own.accountId(), own.sku(), own, List.of(own)));
        }
        Listing root = members.get(0).sku().equals(key) ? members.get(0) : null;
        return Optional.of(new Unit(listing.accountId(), key, root, members));
    }

    // ------------------------------------------------------------------ the move

    /**
     * Writes {@code to} into every member of the unit that does not have it. The caller holds a transaction and the lock of the account, and the members as they are
     * stored now (their versions guard the write).
     *
     * @param familySaveId the save of the family this move is part of, or null for a save of its own (a family only)
     * @return how many rows moved
     */
    int move(Actor actor, Unit unit, ListingStatus to, UUID familySaveId) {
        List<Listing> moving = unit.members().stream().filter(m -> m.status() != to).toList();
        if (moving.isEmpty()) {
            return 0;
        }
        UUID save = familySaveId;
        if (save == null && unit.family()) {
            save = families.startSave(actor.clientId(), unit.accountId(), unit.key(), unit.rootId(), "STATUS", to.name(), actor.accountId());
        }
        for (Listing member : moving) {
            if (!listings.changeStatus(actor.clientId(), member.id(), to, member.version(), actor.accountId(), save)) {
                throw new ListingEditor.VersionConflict(member);
            }
        }
        if (familySaveId == null && save != null) {
            families.finishSave(actor.clientId(), save, moving.size(), unit.members().size() - moving.size());
        }
        log.info("Review: {} listing(s) of the unit {} of client {} are now {} (account {})", moving.size(), unit.rootId(), actor.clientId(), to, actor.accountId());
        return moving.size();
    }

    // ------------------------------------------------------------------ what the other parts ask

    @Override
    public boolean withdraw(Actor actor, Listing member, UUID familySaveId) {
        return unitOf(member).map(unit -> withdraw(actor, unit, familySaveId)).orElse(false);
    }

    private boolean withdraw(Actor actor, Unit unit, UUID familySaveId) {
        if (unit.root() == null || unit.root().status() != ListingStatus.IN_REVIEW) {
            return false;
        }
        endWaiting(actor, unit);
        move(actor, unit, ListingStatus.DRAFT, familySaveId);
        return true;
    }

    /** Ends the round that waits, when there is one, as taken back, and tells the reviewers of its project. */
    private void endWaiting(Actor actor, Unit unit) {
        Round waiting = store.pending(actor.clientId(), unit.rootId()).orElse(null);
        if (waiting != null && store.decide(actor.clientId(), waiting.id(), Outcome.WITHDRAWN, actor.accountId(), 0, false)) {
            Set<UUID> reviewers = reviewers(actor.clientId(), waiting.projectId());
            reviewers.remove(actor.accountId());
            store.notify(actor.clientId(), reviewers, waiting.projectId(), unit.rootId(), NoticeKind.WITHDRAWN, actor.accountId(),
                    waiting.rowsNew() + waiting.rowsChanged(), 0);
        }
    }

    /** Who reviews in a project: its reviewers and leads; a project with neither is reviewed by the OWNERs of the client. */
    Set<UUID> reviewers(UUID clientId, UUID projectId) {
        Set<UUID> found = projects.members(clientId, projectId).stream().filter(m -> m.enabled() && m.consoleRole() != ConsoleRole.TRADEMARK_REVIEWER
                && (m.role() == ProjectRole.REVIEWER || m.role() == ProjectRole.LEAD))
                .map(m -> m.accountId()).collect(Collectors.toCollection(LinkedHashSet::new));
        if (found.isEmpty()) {
            people.findByClientIdOrderByEmail(clientId).stream().filter(p -> p.getRole() == ConsoleRole.OWNER).map(ConsoleAccount::getId).forEach(found::add);
        }
        return found;
    }

    @Override
    public void changed(Actor actor, Collection<Listing> rows) {
        Map<String, Listing> named = new LinkedHashMap<>();
        for (Listing row : rows) {
            String key = row.parentSku() != null && !row.parentSku().isBlank() ? row.parentSku() : row.sku();
            named.putIfAbsent(row.accountId() + "|" + key, row);
        }
        for (Listing row : named.values()) {
            Unit unit = unitOf(row).orElse(null);
            if (unit == null) {
                continue;
            }
            if (withdraw(actor, unit, null)) {
                unit = unitOf(row).orElseThrow();
            }
            follow(actor, unit);
        }
    }

    /**
     * Makes the members follow the root: a row that joined a set takes the set's status (what it holds is not approved all the same: its hash says so). Without a
     * parent nobody waits. A set cannot wait without a round, and "ready to export" is not a status of a reviewed project: both read as a draft.
     */
    private void follow(Actor actor, Unit unit) {
        if (unit.root() == null) {
            for (Listing member : unit.members()) {
                if (member.status() == ListingStatus.IN_REVIEW) {
                    move(actor, new Unit(unit.accountId(), unit.key(), member, List.of(member)), ListingStatus.DRAFT, null);
                }
            }
            return;
        }
        boolean aligned = unit.members().stream().allMatch(m -> m.status() == unit.root().status());
        if (aligned && unit.root().status() != ListingStatus.IN_REVIEW) {
            return;
        }
        ListingStatus target = unit.root().status();
        if (target == ListingStatus.IN_REVIEW && store.pending(actor.clientId(), unit.rootId()).isEmpty()) {
            target = ListingStatus.DRAFT;
        }
        if (!aligned && target == ListingStatus.READY_TO_EXPORT) {
            target = ListingStatus.DRAFT;
        }
        move(actor, unit, target, null);
    }

    @Override
    public void exported(Actor actor, Collection<Listing> rows) {
        Map<UUID, Unit> units = new LinkedHashMap<>();
        for (Listing row : rows) {
            unitOf(row).filter(unit -> unit.root() != null).ifPresent(unit -> units.putIfAbsent(unit.rootId(), unit));
        }
        units.values().stream().filter(unit -> unit.root().status() == ListingStatus.APPROVED).forEach(unit -> move(actor, unit, ListingStatus.EXPORTED, null));
    }

    @Override
    @Transactional
    public void live(Actor actor, Listing listing) {
        listings.lockAccount(listing.accountId());
        unitOf(listing).filter(unit -> unit.root() != null).filter(unit -> unit.root().status() == ListingStatus.APPROVED
                || unit.root().status() == ListingStatus.EXPORTED).ifPresent(unit -> move(actor, unit, ListingStatus.LIVE, null));
    }

    @Override
    @Transactional
    public int toDraft(Actor actor, Listing listing) {
        listings.lockAccount(listing.accountId());
        verification.lockPolicies(actor.clientId(), List.of(listing.accountId()));
        Unit unit = unitOf(listing).orElse(null);
        if (unit == null) {
            return 0;
        }
        if (unit.root() != null && unit.root().status() == ListingStatus.IN_REVIEW) {
            endWaiting(actor, unit);
        }
        int moved = move(actor, unit, ListingStatus.DRAFT, null);
        if (!verification.required(actor.clientId(), unit.accountId())) {
            return moved;
        }
        int revoked = store.revokeApprovals(actor.clientId(), unit.accountId(), unit.members().stream().map(Listing::id).toList());
        if (revoked > 0) {
            log.info("Review approval withdrawn client={} account={} listing={} actor={} rows={}",
                    actor.clientId(), unit.accountId(), unit.rootId(), actor.accountId(), revoked);
        }
        return Math.max(moved, revoked);
    }

    // ------------------------------------------------------------------ the review stops being asked for

    /**
     * A project stopped asking for a review (or an account moved to one that does not): nothing may stay in a status the other flow does not know. Units that wait or
     * were sent back are drafts again. Approved ones are "ready to export" in legacy mode. A strict account uses its ordinary readiness action.
     */
    @Transactional
    public void release(Actor actor, UUID projectId, UUID accountId, boolean stillRequired) {
        List<String> statuses = stillRequired ? List.of("IN_REVIEW") : List.of("IN_REVIEW", "CHANGES_REQUESTED", "APPROVED");
        Map<UUID, Boolean> strictAccounts = new java.util.HashMap<>();
        for (UUID id : store.listingsIn(actor.clientId(), projectId, accountId, statuses)) {
            Listing found = listings.find(actor.clientId(), id).orElse(null);
            if (found == null) {
                continue;
            }
            listings.lockAccount(found.accountId());
            Unit unit = unitOf(found).orElseThrow();
            Listing head = unit.root() != null ? unit.root() : found;
            if (head.status() == ListingStatus.IN_REVIEW) {
                endWaiting(actor, unit);
            }
            boolean legacyReady = !stillRequired && head.status() == ListingStatus.APPROVED && !strictAccounts.computeIfAbsent(unit.accountId(), sellerAccountId -> {
                verification.lockPolicies(actor.clientId(), List.of(sellerAccountId));
                return verification.required(actor.clientId(), sellerAccountId);
            });
            move(actor, unit, legacyReady ? ListingStatus.READY_TO_EXPORT : ListingStatus.DRAFT, null);
        }
    }

    /** What was approved of these rows, for a caller that has them. */
    Map<UUID, RowState> states(UUID clientId, List<Listing> members) {
        return store.states(clientId, members.stream().map(Listing::id).toList());
    }
}
