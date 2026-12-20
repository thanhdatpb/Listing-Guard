package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingHistory;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Result;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Verdict;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.HistorySnapshot;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Blocker;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.CellConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.FamilyConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowFailure;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowInput;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.SaveResult;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.StatusAborted;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.StatusResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Amazon product families (ADR-069): which listings are a family, the one save of a whole family, and the change of its status and person responsible as a
 * whole. A family is the parent row of an Amazon account and the listings that name its SKU as their parent; the status and the person responsible of the parent
 * are the family's, and a change of either is written to every member in one transaction under the lock of the account. The content of each listing still goes
 * through {@link ListingEditor} (its version, its history, its event), the gate through {@link ListingStatusService} and what a person may do through
 * {@link WorkspaceAccess}; nothing here writes a cell of its own. The log carries ids and counts, never a cell.
 */
@Service
@FamiliesEnabled
public class FamilyService {

    private static final Logger log = LoggerFactory.getLogger(FamilyService.class);

    private final WorkspaceAccess access;
    private final WorkspaceAccounts accounts;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final ListingEditor editor;
    private final ListingStatusService statusService;
    private final ListingHistory history;
    private final WorkspaceFamilies store;

    /** The review (ADR-072); null while it is off, and then nothing here asks anything of it. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.ReviewHooks> reviewProvider;

    /** Looked up when it is used, not when the bean is made: the review uses this class, so a plain reference would be a circle. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReview(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.ReviewHooks> review) {
        this.reviewProvider = review;
    }

    /** The review when the listings of this account are reviewed, else null. */
    private com.thanhdatpb.listingguard.api.workspace.ReviewHooks reviewOf(Actor actor, UUID accountId) {
        com.thanhdatpb.listingguard.api.workspace.ReviewHooks review = reviewProvider == null ? null : reviewProvider.getIfAvailable();
        return review != null && review.required(actor, accountId) ? review : null;
    }

    public FamilyService(WorkspaceAccess access, WorkspaceAccounts accounts, WorkspaceTemplates templates, WorkspaceListings listings, ListingEditor editor,
                         ListingStatusService statusService, ListingHistory history, WorkspaceFamilies store) {
        this.access = access;
        this.accounts = accounts;
        this.templates = templates;
        this.listings = listings;
        this.editor = editor;
        this.statusService = statusService;
        this.history = history;
        this.store = store;
    }

    // ------------------------------------------------------------------ which family

    /**
     * The family a listing is a member of, when the person sees the listing: a parent, a child of a parent that exists, or a child whose parent is missing (an
     * orphan: its family is every child that names the same missing parent). Empty for an Etsy listing, an Amazon listing that stands alone and a listing the
     * person may not see (a 404 of the page).
     */
    public Optional<Family> family(Actor actor, UUID listingId) {
        Optional<Listing> listing = access.listing(actor, listingId);
        return listing.flatMap(found -> familyOf(actor, found));
    }

    /** The same for a listing that was found already. */
    public Optional<Family> familyOf(Actor actor, Listing listing) {
        // a child names its parent; a listing that has no parent is the parent of whoever names its SKU: either way one statement reads the whole family, and a listing
        // with no children (or of an Etsy shop) has a family of none
        return load(actor.clientId(), listing.accountId(), listing.parentSku() != null ? listing.parentSku() : listing.sku());
    }

    private Optional<Family> load(UUID clientId, UUID accountId, String parentSku) {
        List<Listing> members = listings.familyMembers(clientId, accountId, parentSku);
        if (members.isEmpty()) {
            return Optional.empty();
        }
        Listing parent = members.get(0).sku().equals(parentSku) ? members.get(0) : null;
        List<Listing> children = parent == null ? members : members.subList(1, members.size());
        if (children.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Family(accountId, parentSku, parent, children));
    }

    private Family require(Actor actor, UUID rootId) {
        return family(actor, rootId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
    }

    // ------------------------------------------------------------------ the save of a family

    /**
     * Saves what a person typed into the grid of a family: one transaction under the lock of the account. A listing that the typed values leave as it is is not
     * written (no version, no history, no event); each listing that changes goes through {@link ListingEditor#save} with the id of this save, so its history says
     * which save it was part of. When some of the listings were saved by someone else after the page was opened and the person changed a cell of them, nothing is
     * written and {@link FamilyConflict} lists the cells; a listing the person did not change is never a conflict. A family that was ready goes back to a draft as a
     * whole (what was approved is not what is there now).
     *
     * @throws FamilyConflict a listing the person changed was changed by someone else
     * @throws RowFailure     what was typed cannot be a listing (a cell longer than a sheet holds, a parent that is missing)
     * @throws WorkspaceException {@code listing.unknown} for a row that is not in the family, {@code forbidden} for a row the person may not change
     */
    @Transactional
    public SaveResult save(Actor actor, UUID rootId, List<RowInput> inputs) {
        return save(actor, rootId, inputs, "SAVE", true);
    }

    /**
     * The same, recorded as a save of {@code kind} (ADR-073: {@code BULK}, a bulk fix) and, without {@code announce}, leaving the caller to tell the audit once of
     * all it wrote.
     */
    @Transactional
    public SaveResult save(Actor actor, UUID rootId, List<RowInput> inputs, String kind, boolean announce) {
        Family seen = require(actor, rootId);
        listings.lockAccount(seen.accountId());
        Family family = load(actor.clientId(), seen.accountId(), seen.parentSku()).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        SellerAccount account = accounts.find(actor.clientId(), family.accountId()).orElseThrow(() -> new WorkspaceException("account.unknown"));
        Map<UUID, Listing> members = new LinkedHashMap<>();
        family.members().forEach(member -> members.put(member.id(), member));
        Map<UUID, Template> templateOf = new HashMap<>();
        List<RowConflict> conflicts = new ArrayList<>();
        List<RowInput> changed = new ArrayList<>();
        int unchanged = 0;
        for (RowInput input : inputs) {
            Listing stored = members.get(input.listingId());
            if (stored == null) {
                throw new WorkspaceException("listing.unknown");
            }
            Template template = templateOf.computeIfAbsent(stored.templateId(),
                    id -> templates.find(actor.clientId(), id).orElseThrow(() -> new WorkspaceException("template.none")));
            if (stored.version() != input.version()) {
                // someone saved this listing after the page was opened: only what the person changed counts, never the cells they did not touch
                Optional<RowConflict> conflict = conflictOf(actor, stored, template, account, input);
                if (conflict.isPresent()) {
                    conflicts.add(conflict.get());
                } else {
                    unchanged++;
                }
                continue;
            }
            Listing built;
            try {
                built = editor.draftOf(stored, template, account, input.typed());
            } catch (WorkspaceException e) {
                throw new RowFailure(stored.id(), stored.sku(), e.code());
            }
            if (built.data().equals(stored.data()) && Objects.equals(built.designText(), stored.designText())) {
                unchanged++;
            } else {
                changed.add(input);
            }
        }
        if (!conflicts.isEmpty()) {
            throw new FamilyConflict(conflicts);
        }
        for (RowInput input : changed) {
            Listing stored = members.get(input.listingId());
            if (!access.canEdit(actor, stored.accountId(), stored.ownerAccountId())) {
                throw new WorkspaceException("forbidden");
            }
        }
        if (changed.isEmpty()) {
            return new SaveResult(null, 0, unchanged, false);
        }
        UUID root = family.rootId();
        UUID saveId = store.startSave(actor.clientId(), family.accountId(), family.parentSku(), root, kind, null, actor.accountId());
        boolean reverted = false;
        Map<UUID, Long> versions = new HashMap<>();
        members.forEach((id, member) -> versions.put(id, member.version()));
        var review = reviewOf(actor, family.accountId());
        List<Listing> asTheyAre = family.members();
        if (review != null && review.withdraw(actor, asTheyAre.get(0), saveId)) {
            // a set that waited is a draft again before its rows are written (ADR-072 §3): the versions below are the new ones
            asTheyAre = load(actor.clientId(), family.accountId(), family.parentSku()).orElseThrow().members();
            asTheyAre.forEach(member -> versions.put(member.id(), member.version()));
            reverted = true;
        }
        for (Listing member : asTheyAre) {
            if (member.status() == ListingStatus.READY_TO_EXPORT) {
                // the whole family goes back before its listings are written, so no listing is left ready while another is not, and the versions below are the new ones
                if (!listings.changeStatus(actor.clientId(), member.id(), ListingStatus.DRAFT, member.version(), actor.accountId(), saveId)) {
                    throw new ListingEditor.VersionConflict(member);
                }
                versions.put(member.id(), member.version() + 1);
                reverted = true;
            }
        }
        for (RowInput input : changed) {
            Listing stored = members.get(input.listingId());
            try {
                editor.save(actor, stored.id(), versions.get(stored.id()), input.typed(), saveId, announce);
            } catch (WorkspaceException e) {
                if ("forbidden".equals(e.code())) {
                    throw e;
                }
                throw new RowFailure(stored.id(), stored.sku(), e.code());
            }
        }
        store.finishSave(actor.clientId(), saveId, changed.size(), unchanged);
        log.info("Family {} of account {} of client {} saved: {} listing(s) written, {} left as they were{}", family.parentSku(), family.accountId(),
                actor.clientId(), changed.size(), unchanged, reverted ? ", back to a draft" : "");
        return new SaveResult(saveId, changed.size(), unchanged, reverted);
    }

    /** The cells of a listing that the person changed since the page they saved from was opened, with what is stored now; empty when they changed none. */
    private Optional<RowConflict> conflictOf(Actor actor, Listing current, Template template, SellerAccount account, RowInput input) {
        Optional<HistorySnapshot> snapshot = history.snapshot(actor.clientId(), current.id(), input.version());
        Map<String, String> was = snapshot.map(HistorySnapshot::data).orElse(null);
        List<CellConflict> cells = new ArrayList<>();
        for (ListingEditor.Field field : editor.layout(template, account, current.data(), false).all()) {
            if (field.readOnly() || !input.typed().containsKey(field.key())) {
                continue;
            }
            String theirs = current.data().getOrDefault(field.key(), "");
            String yours = input.typed().get(field.key()).replace("\r\n", "\n");
            String before = was == null ? null : was.getOrDefault(field.key(), "");
            boolean theirsChanged = before != null && !before.equals(theirs);
            // without the version the page was made from, a cell that differs from what is stored is the person's
            boolean yoursChanged = before == null ? !yours.equals(theirs) : !yours.equals(before);
            if (yoursChanged) {
                cells.add(new CellConflict(field.key(), field.header().isBlank() ? field.key() : field.header(), before, yours, theirs, true, theirsChanged));
            }
        }
        String typedDesign = input.typed().get(ListingEditor.DESIGN_KEY);
        if (typedDesign != null) {
            String theirs = Objects.requireNonNullElse(current.designText(), "");
            String yours = typedDesign.replace("\r\n", "\n").strip();
            String before = snapshot.map(s -> Objects.requireNonNullElse(s.designText(), "")).orElse(null);
            boolean theirsChanged = before != null && !before.equals(theirs);
            if (before == null ? !yours.equals(theirs) : !yours.equals(before)) {
                cells.add(new CellConflict(ListingEditor.DESIGN_KEY, "", before, yours, theirs, true, theirsChanged));
            }
        }
        return cells.isEmpty() ? Optional.empty() : Optional.of(new RowConflict(current.id(), current.sku(), cells));
    }

    // ------------------------------------------------------------------ the status and the person responsible of a family

    /**
     * What the gate says of every member of a family (one answer for the page). The gate is {@link ListingStatusService}'s; this only asks it of each member.
     */
    public Map<UUID, Verdict> gate(Actor actor, Family family) {
        return statusService.verdictsOf(actor.clientId(), family.members());
    }

    /**
     * "Ready to export" for a whole family: only when every member passes the gate (or an ADMIN's reason holds for it), and then every member moves in one
     * transaction. The parent must be a draft (it is the family's status). A member the gate holds back is named in the answer and nothing is written. A person
     * who may not change a member, or a member changed meanwhile, aborts the whole move.
     *
     * @throws StatusAborted a member could not move; nothing was written
     */
    @Transactional
    public StatusResult markReady(Actor actor, UUID rootId, boolean open, String reason) {
        Family seen = require(actor, rootId);
        if (reviewOf(actor, seen.accountId()) != null) {
            throw new WorkspaceException("review.required");
        }
        if (seen.orphan()) {
            throw new WorkspaceException("family.orphan");
        }
        listings.lockAccount(seen.accountId());
        Family family = load(actor.clientId(), seen.accountId(), seen.parentSku()).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (family.orphan()) {
            throw new WorkspaceException("family.orphan");
        }
        if (family.parent().status() != ListingStatus.DRAFT) {
            throw new WorkspaceException("family.not_draft");
        }
        if (!access.canEdit(actor, family.accountId(), family.parent().ownerAccountId())) {
            throw new WorkspaceException("forbidden");
        }
        statusService.lockTrademarkPolicies(actor.clientId(), List.of(family.accountId()));
        Map<UUID, Verdict> verdicts = gate(actor, family);
        List<Blocker> blockers = new ArrayList<>();
        for (Listing member : family.members()) {
            Verdict verdict = verdicts.get(member.id());
            if (!verdict.mayGo()) {
                blockers.add(new Blocker(member.id(), member.sku(), verdict));
            }
        }
        if (!blockers.isEmpty() && (!open || blockers.stream().anyMatch(blocker -> blocker.verdict().mandatoryBlock()))) {
            return new StatusResult(false, false, blockers);
        }
        List<UUID> drafts = family.members().stream().filter(m -> m.status() == ListingStatus.DRAFT).map(Listing::id).toList();
        List<ListingStatusService.Outcome> outcomes = statusService.markReady(actor, drafts, open, reason, true);
        boolean allMoved = outcomes.stream().allMatch(o -> o.result() == Result.MOVED || o.result() == Result.MOVED_OPENED);
        if (!allMoved) {
            // a family is never half ready: the transaction ends here with nothing written
            throw new StatusAborted(outcomes);
        }
        UUID saveId = store.startSave(actor.clientId(), family.accountId(), family.parentSku(), family.rootId(), "STATUS", ListingStatus.READY_TO_EXPORT.name(),
                actor.accountId());
        store.finishSave(actor.clientId(), saveId, family.members().size(), 0);
        log.info("Family {} of account {} of client {} is ready to export: {} listing(s){}", family.parentSku(), family.accountId(), actor.clientId(),
                drafts.size(), blockers.isEmpty() ? "" : ", a reason opened the gate");
        return new StatusResult(true, !blockers.isEmpty(), blockers);
    }

    /**
     * A whole family back to a draft (a person's choice, never a gate): every member that is not a draft, in one transaction. Returns how many members moved.
     */
    @Transactional
    public int markDraft(Actor actor, UUID rootId) {
        Family seen = require(actor, rootId);
        listings.lockAccount(seen.accountId());
        Family family = load(actor.clientId(), seen.accountId(), seen.parentSku()).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        int moved = 0;
        for (Listing member : family.members()) {
            if (!access.canEdit(actor, member.accountId(), member.ownerAccountId())) {
                throw new WorkspaceException("forbidden");
            }
        }
        var review = reviewOf(actor, family.accountId());
        if (review != null) {
            return review.toDraft(actor, family.members().get(0));
        }
        UUID saveId = null;
        for (Listing member : family.members()) {
            if (member.status() != ListingStatus.DRAFT) {
                if (saveId == null) {
                    saveId = store.startSave(actor.clientId(), family.accountId(), family.parentSku(), family.rootId(), "STATUS", ListingStatus.DRAFT.name(),
                            actor.accountId());
                }
                if (!listings.changeStatus(actor.clientId(), member.id(), ListingStatus.DRAFT, member.version(), actor.accountId(), saveId)) {
                    throw new ListingEditor.VersionConflict(member);
                }
                moved++;
            }
        }
        if (saveId != null) {
            store.finishSave(actor.clientId(), saveId, moved, family.members().size() - moved);
        }
        return moved;
    }

    /**
     * The person responsible for a whole family: the parent's and every child's, in one transaction. Only a person who may change the responsible person of the
     * account's listings, and only to a person who may be responsible there. Returns how many listings were written (those that already had this person are not).
     */
    @Transactional
    public int changeOwner(Actor actor, UUID rootId, UUID ownerId) {
        Family seen = require(actor, rootId);
        if (!access.canChangeOwner(actor, seen.accountId())) {
            throw new WorkspaceException("forbidden");
        }
        if (ownerId != null && !access.mayBeResponsible(actor, seen.accountId(), ownerId)) {
            throw new WorkspaceException("owner.unknown");
        }
        listings.lockAccount(seen.accountId());
        Family family = load(actor.clientId(), seen.accountId(), seen.parentSku()).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        UUID saveId = null;
        int written = 0;
        for (Listing member : family.members()) {
            if (java.util.Objects.equals(member.ownerAccountId(), ownerId)) {
                continue;
            }
            if (saveId == null) {
                saveId = store.startSave(actor.clientId(), family.accountId(), family.parentSku(), family.rootId(), "OWNER", null, actor.accountId());
            }
            if (!listings.changeOwner(actor.clientId(), member.id(), ownerId, member.version(), actor.accountId(), saveId)) {
                throw new ListingEditor.VersionConflict(member);
            }
            written++;
        }
        if (saveId != null) {
            store.finishSave(actor.clientId(), saveId, written, family.members().size() - written);
        }
        return written;
    }

    /** The members of a family whose status or person responsible is not the parent's: the page says so, and what to do about it is to send the family back to a draft. */
    public static Set<UUID> divergent(Family family) {
        Set<UUID> out = new java.util.LinkedHashSet<>();
        if (family.parent() == null) {
            return out;
        }
        for (Listing child : family.children()) {
            if (child.status() != family.parent().status() || !java.util.Objects.equals(child.ownerAccountId(), family.parent().ownerAccountId())) {
                out.add(child.id());
            }
        }
        return out;
    }

    /** Whether a listing of this seller account can be in a family at all: only an Amazon account has them. */
    public static boolean amazon(SellerAccount account) {
        return account.marketplace() == Marketplace.AMAZON;
    }
}
