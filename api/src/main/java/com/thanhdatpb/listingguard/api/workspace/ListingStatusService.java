package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceOverrides.Override;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.TrademarkReason;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Draft to ready to export", for a selection (ADR-062 §7, adjusted by ADR-063 §1), and the one gate that the export also asks. With
 * {@code block-on-error} true (the default), a listing cannot go while its latest audit of the text it has now says an ERROR or a HIGH
 * trademark risk, while it was not checked (no result, or a result of older text), or while its trademark part did not run for a cause that
 * can pass or be mended (a catalog being loaded, a rule that failed). A trademark part that did not run because the client has no trademark
 * set-up (no catalog served and no watchlist, or a plan without the pack) does not hold the listing back, and the listing is said to be
 * unchecked for trademark wherever it is shown. A client with a watchlist and no catalog is not held back either (ADR-064 §3): its listings are
 * said to be unchecked for the catalog; a HIGH hit of the watchlist is still an error. With the background audit off no listing has a result, so every listing is unchecked and
 * held back; {@code block-on-error=false} switches the gate off. An ADMIN can open the block with a reason; the reason is stored with who,
 * when, the content hash and the audit's state, and counts only while the listing's content is that one.
 */
@Service
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class ListingStatusService {

    private static final Logger log = LoggerFactory.getLogger(ListingStatusService.class);

    /** Why a listing is held back; the words of {@code workspace.status.block.<name>}. */
    public enum Block {
        ERROR, HIGH, UNCHECKED, INCOMPLETE,
        TRADEMARK_UNCHECKED, TRADEMARK_PENDING, TRADEMARK_CONTENT_CHANGED, TRADEMARK_UNVERIFIED,
        TRADEMARK_WATCHLIST_ONLY, TRADEMARK_CATALOG_UNAVAILABLE, TRADEMARK_CATALOG_CHANGED, TRADEMARK_SERVICE_UNAVAILABLE,
        /** the project asks for a human look at the printed design (ADR-107) */
        DESIGN_TEXT_MISSING, DESIGN_UNCONFIRMED, DESIGN_CHANGED;

        public boolean design() {
            return this == DESIGN_TEXT_MISSING || this == DESIGN_UNCONFIRMED || this == DESIGN_CHANGED;
        }

        /** What a reviewer settles while the set waits for them: it does not keep a listing from being sent to the review. */
        private boolean awaitsReviewer() {
            return this == DESIGN_UNCONFIRMED || this == DESIGN_CHANGED;
        }

        public boolean mandatory() {
            return switch (this) {
                case ERROR, HIGH, UNCHECKED, INCOMPLETE -> false;
                default -> true;
            };
        }
    }

    public enum Result {
        /** moved to ready */
        MOVED,
        /** moved after an ADMIN opened the block with a reason */
        MOVED_OPENED,
        /** held back by the check */
        BLOCKED,
        /** not a draft */
        NOT_DRAFT,
        /** the person may not change this listing */
        FORBIDDEN,
        /** changed by someone else meanwhile */
        CONFLICT,
        /** not a listing of the client */
        UNKNOWN,
        /** a member of an Amazon family: a family is made ready as a whole, on the page of the family (ADR-069) */
        FAMILY,
        /** its project asks for a review: it is sent to the review, not made ready (ADR-072) */
        REVIEW
    }

    /**
     * What the gate says of a listing now. {@code opened} is a valid reason of an ADMIN; {@code state} is the audit's state, NONE or STALE.
     * {@code trademarkChecked} is true when the audit of this very content ran its trademark part in full, whether or not the gate is on;
     * {@code trademarkReason} is why it did not, when there is an audit of this content (null otherwise).
     */
    public record Verdict(UUID id, String sku, Set<Block> blocks, String state, Override opened, boolean trademarkChecked,
                          TrademarkReason trademarkReason, boolean requiresTrademarkVerification) {

        /** True when the listing may go now: nothing blocks it, or a reason of an ADMIN is valid for this very content. */
        public boolean mayGo() {
            return blocks.isEmpty() || opened != null && !mandatoryBlock();
        }

        public boolean mandatoryBlock() {
            return blocks.stream().anyMatch(Block::mandatory);
        }

        public boolean designBlock() {
            return blocks.stream().anyMatch(Block::design);
        }

        /** {@link #mayGo} for sending to the review: a confirmation the reviewer has still to give does not count against it (ADR-107). */
        public boolean mayBeSent() {
            List<Block> others = blocks.stream().filter(block -> !block.awaitsReviewer()).toList();
            return others.isEmpty() || opened != null && others.stream().noneMatch(Block::mandatory);
        }

        /** Whether something that no reason can open keeps the listing from being sent. */
        public boolean mandatoryBlockToSend() {
            return blocks.stream().anyMatch(block -> block.mandatory() && !block.awaitsReviewer());
        }

        /**
         * True when the audit of this very content looked at the client's watchlist only, because no catalog is served (ADR-064 §3). The gate does not
         * hold such a listing back for that, and the status page, the export screen and the export log say it was not checked against the catalog.
         */
        public boolean catalogUnchecked() {
            return trademarkReason != null && trademarkReason.catalogUnchecked();
        }
    }

    public record Outcome(UUID id, String sku, Result result, Set<Block> blocks) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final WorkspaceOverrides overrides;
    private final ObjectProvider<AuditStore> audits;
    private final boolean blockOnError;
    private final ObjectProvider<com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles> profiles;
    /** The Amazon product families (ADR-069); null while they are off, and then the status service is what it was. */
    private org.springframework.beans.factory.ObjectProvider<FamilyHooks> familyProvider;

    /** Looked up when it is used, not when the bean is made: the families use this class, so a plain reference would be a circle. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setFamilies(org.springframework.beans.factory.ObjectProvider<FamilyHooks> families) {
        this.familyProvider = families;
    }

    private FamilyHooks families() {
        return familyProvider == null ? null : familyProvider.getIfAvailable();
    }

    /** The review (ADR-072); null while it is off, and then nothing here asks anything of it. */
    private org.springframework.beans.factory.ObjectProvider<ReviewHooks> reviewProvider;

    /** Looked up when it is used, not when the bean is made: the review uses this class, so a plain reference would be a circle. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReview(org.springframework.beans.factory.ObjectProvider<ReviewHooks> review) {
        this.reviewProvider = review;
    }

    /** The review when the listings of this account are reviewed, else null. */
    private ReviewHooks reviewOf(Actor actor, UUID accountId) {
        ReviewHooks review = reviewProvider == null ? null : reviewProvider.getIfAvailable();
        return review != null && review.required(actor, accountId) ? review : null;
    }

    /** The requirements of the account's template (ADR-071); null while they are off or where the service is built by hand, and then every result is as fresh as its text. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> requirementProvider;

    @org.springframework.beans.factory.annotation.Autowired
    void setRequirements(
            org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> requirements) {
        this.requirementProvider = requirements;
    }

    /** The input hash an audit of this listing has now: the standard fields, and the columns its template's requirements look at (ADR-071). */
    public String inputHash(UUID clientId, Listing l) {
        var service = requirementProvider == null ? null : requirementProvider.getIfAvailable();
        return com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService.inputHash(service, clientId, l);
    }

    /**
     * Whether the audit applied the requirements of the listing's template that are in force now (ADR-071 §6): a template read again or marked by hand and not yet
     * audited again holds its listings back as unchecked, so the gate never decides on requirements that are gone. Always true while the requirements are off.
     */
    private boolean requirementsCurrent(UUID clientId, Listing l, StoredAudit audit) {
        var service = requirementProvider == null ? null : requirementProvider.getIfAvailable();
        return service == null || java.util.Objects.equals(audit.templateRequirementsVersion(), service.version(clientId, l.templateId()));
    }

    /** The gate without rule profiles (ADR-067 is off): every result is as fresh as its text. */
    public ListingStatusService(WorkspaceAccess access, WorkspaceListings listings, WorkspaceOverrides overrides, ObjectProvider<AuditStore> audits,
                                boolean blockOnError) {
        this(access, listings, overrides, audits, blockOnError,
                new org.springframework.beans.factory.support.StaticListableBeanFactory().getBeanProvider(com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles.class));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ListingStatusService(WorkspaceAccess access, WorkspaceListings listings, WorkspaceOverrides overrides, ObjectProvider<AuditStore> audits,
                                @Value("${listing-guard.workspace.block-on-error:true}") boolean blockOnError,
                                ObjectProvider<com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles> profiles) {
        this.profiles = profiles;
        this.access = access;
        this.listings = listings;
        this.overrides = overrides;
        this.audits = audits;
        this.blockOnError = blockOnError;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private StrictTrademarkVerification verification;

    private StrictTrademarkVerification.Batch verificationFor(UUID clientId, java.util.Collection<Listing> rows) {
        return verification == null ? StrictTrademarkVerification.Batch.legacy() : verification.read(clientId, rows, auditActive());
    }

    public void lockTrademarkPolicies(UUID clientId, java.util.Collection<UUID> accountIds) {
        if (verification != null) {
            verification.lockPolicies(clientId, accountIds);
        }
    }

    public void lockStrictExportRows(UUID clientId, UUID accountId, java.util.Collection<UUID> ids) {
        if (verification != null) {
            verification.lockExportRows(clientId, accountId, ids);
        }
    }

    /** Whether the gate can hold anything back: {@code block-on-error} is not switched off. */
    public boolean gateActive() {
        return blockOnError;
    }

    /** Whether the background audit is on, so a listing can have a result at all; with it off the gate holds every listing back as unchecked. */
    public boolean auditActive() {
        return audits.getIfAvailable() != null;
    }

    /** What the gate says of each of these listings of the client, by id; a listing that is not the client's is absent. */
    public Map<UUID, Verdict> verdicts(UUID clientId, Iterable<UUID> ids) {
        List<UUID> wanted = new ArrayList<>();
        ids.forEach(wanted::add);
        Map<UUID, Listing> found = listings.findMany(clientId, wanted);
        return verdictsOf(clientId, found.values());
    }

    public Map<UUID, Verdict> verdictsOf(UUID clientId, java.util.Collection<Listing> found) {
        AuditStore store = audits.getIfAvailable();
        Map<UUID, StoredAudit> stored = store == null ? Map.of() : store.audits(clientId, found.stream().map(Listing::id).toList());
        return verdictsOf(clientId, found, stored);
    }

    /** Reuses the persisted audits already loaded for the same batch. */
    public Map<UUID, Verdict> verdictsOf(UUID clientId, java.util.Collection<Listing> found, Map<UUID, StoredAudit> stored) {
        Map<UUID, Verdict> verdicts = new LinkedHashMap<>();
        AuditStore store = audits.getIfAvailable();
        Map<UUID, Override> opened = overrides.latest(clientId, found.stream().map(Listing::id).toList());
        // ADR-067 §6: with the rule profiles on, a result counts only if it applied the version of its project's profile that is current now (one statement
        // for the batch); a profile changed and not yet audited again holds the listing back as unchecked, so the gate never decides on levels the project
        // no longer has. Off: every result is as fresh as its text, as before
        var ruleProfiles = profiles.getIfAvailable();
        Map<UUID, Integer> profileVersions = ruleProfiles == null || found.isEmpty() ? Map.of() : ruleProfiles.versionsByAccount(clientId);
        var strict = verificationFor(clientId, found);
        for (Listing l : found) {
            verdicts.put(l.id(), verdictFor(clientId, l, stored.get(l.id()), opened.get(l.id()), store, null, ruleProfiles != null, profileVersions.get(l.accountId()), strict));
        }
        return verdicts;
    }

    /**
     * What the gate says of several listings whose audits the caller has already read (ADR-069: the page of a family reads the audits and the findings of its
     * members in two statements and asks for the gate of all of them). Same rules as {@link #verdictsOf}; the reasons of an ADMIN are read in one statement for the
     * listings that something holds back.
     *
     * @param stored         the stored audits by listing (a listing without one is absent)
     * @param findings       the findings by listing, or null to read them when a listing has an error
     * @param profileVersion the version of the profile of the listings' project now, or null with the profiles off or no project (the listings are of one account)
     */
    public Map<UUID, Verdict> verdictsRead(UUID clientId, java.util.Collection<Listing> found, Map<UUID, StoredAudit> stored, Map<UUID, List<StoredFinding>> findings,
                                           Integer profileVersion, boolean profilesOn) {
        AuditStore store = audits.getIfAvailable();
        Map<UUID, Verdict> verdicts = new LinkedHashMap<>();
        List<UUID> held = new ArrayList<>();
        var strict = verificationFor(clientId, found);
        for (Listing l : found) {
            Verdict first = verdictFor(clientId, l, stored.get(l.id()), null, store, findings == null ? null : findings.getOrDefault(l.id(), List.of()), profilesOn,
                    profileVersion, strict);
            verdicts.put(l.id(), first);
            if (!first.blocks().isEmpty()) {
                held.add(l.id());
            }
        }
        if (!held.isEmpty()) {
            Map<UUID, Override> reasons = overrides.latest(clientId, held);
            for (Listing l : found) {
                if (reasons.containsKey(l.id())) {
                    verdicts.put(l.id(), verdictFor(clientId, l, stored.get(l.id()), reasons.get(l.id()), store, findings == null ? null : findings.getOrDefault(l.id(), List.of()),
                            profilesOn, profileVersion, strict));
                }
            }
        }
        return verdicts;
    }

    /**
     * What the gate says of one listing whose audit the caller has already read (ADR-068: the listing page reads the audit and the project's profile once
     * for the whole page). Same rules as {@link #verdictsOf}; the reason of an ADMIN is read only when something holds the listing back.
     *
     * @param audit          the stored audit of the listing, or null
     * @param profileVersion the version of the profile of the listing's project now, or null with the profiles off or no project
     * @param profilesOn     whether the rule profiles are on
     */
    public Verdict verdictOf(UUID clientId, Listing listing, StoredAudit audit, List<StoredFinding> findings, Integer profileVersion, boolean profilesOn) {
        AuditStore store = audits.getIfAvailable();
        var strict = verificationFor(clientId, List.of(listing));
        Verdict first = verdictFor(clientId, listing, audit, null, store, findings, profilesOn, profileVersion, strict);
        if (first.blocks().isEmpty()) {
            return first;
        }
        Override reason = overrides.latest(clientId, List.of(listing.id())).get(listing.id());
        return verdictFor(clientId, listing, audit, reason, store, findings, profilesOn, profileVersion, strict);
    }

    /** {@code findings}: the findings of {@code audit} when the caller has them, null to read them when they are needed (an error: whether one is HIGH). */
    private Verdict verdictFor(UUID clientId, Listing l, StoredAudit audit, Override reason, AuditStore store, List<StoredFinding> findings, boolean profilesOn,
                               Integer profileVersion, StrictTrademarkVerification.Batch strict) {
        Set<Block> blocks = EnumSet.noneOf(Block.class);
        boolean current = audit != null && !audit.picturesChanged() && audit.inputHash().equals(inputHash(clientId, l))
                && (!profilesOn || java.util.Objects.equals(audit.ruleProfileVersion(), profileVersion)) && requirementsCurrent(clientId, l, audit);
        String state = audit == null ? "NONE" : current ? audit.state().name() : "STALE";
        if (gateActive()) {
            if (!current) {
                // no result, a result of older text, or no audit at all: a listing is never "ready" on a guess (ADR-061 §4)
                blocks.add(Block.UNCHECKED);
            } else {
                if (audit.errorCount() > 0) {
                    blocks.add(Block.ERROR);
                    if ((findings != null ? findings : store.findings(clientId, l.id())).stream().map(StoredFinding::level).anyMatch(level -> level == Level.HIGH)) {
                        blocks.add(Block.HIGH);
                    }
                }
                // a result stored before V60 has no reason: it holds back until the audit is made again (ADR-063 §1)
                if (audit.trademarkReason() == null || audit.trademarkReason().holdsBack()) {
                    blocks.add(Block.INCOMPLETE);
                }
            }
        }
        Block mandatory = strict.block(l, audit, current);
        if (mandatory != null) {
            blocks.add(mandatory);
        }
        Block design = strict.design(l);
        if (design != null) {
            blocks.add(design);
        }
        return new Verdict(l.id(), l.sku(), blocks, state, reason != null && reason.contentHash().equals(l.contentHash()) ? reason : null,
                mandatory == null && current && audit.trademarkRan(), current ? audit.trademarkReason() : null, strict.required(l.accountId()));
    }

    /**
     * Moves the drafts among {@code ids} to "ready to export". A listing that the gate holds back stays a draft and is reported, unless
     * {@code open} is set by an ADMIN with a reason: then the reason is stored for each such listing and it goes. Listings of other people
     * that the actor may not change, listings that are not drafts and listings changed meanwhile are reported and left alone.
     */
    @Transactional
    public List<Outcome> markReady(Actor actor, java.util.Collection<UUID> ids, boolean open, String reason) {
        return markReady(actor, ids, open, reason, false);
    }

    /**
     * The same for the members of a family, which only the family makes ready (ADR-069): {@code asFamily} says the caller is the family service, which has
     * asked the gate about every member and moves them all or none. Without it a member of a family is reported as {@link Result#FAMILY} and left alone, so a
     * family is never half ready.
     */
    @Transactional
    public List<Outcome> markReady(Actor actor, java.util.Collection<UUID> ids, boolean open, String reason, boolean asFamily) {
        String why = reason == null ? "" : reason.strip();
        if (open) {
            // an ADMIN opens a blocked listing; with the projects on, a lead of the project or an OWNER does, and an ADMIN does not (ADR-066)
            var rules = access.projects();
            if (rules == null ? !actor.admin() : !rules.canAnywhere(actor, com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation.OPEN_GATE)) {
                throw new WorkspaceException("status.open.admin");
            }
            if (why.isEmpty() || why.codePointCount(0, why.length()) > WorkspaceOverrides.REASON_MAX) {
                throw new WorkspaceException("status.open.reason");
            }
        }
        Set<UUID> wanted = new LinkedHashSet<>(ids);
        Map<UUID, Listing> found = access.listings(actor, wanted);
        List<UUID> accounts = found.values().stream().map(Listing::accountId).distinct().sorted().toList();
        accounts.forEach(listings::lockAccount);
        lockTrademarkPolicies(actor.clientId(), accounts);
        found = access.listings(actor, wanted);
        Map<UUID, Verdict> verdicts = verdictsOf(actor.clientId(), found.values());
        List<Outcome> outcomes = new ArrayList<>();
        for (UUID id : wanted) {
            Listing l = found.get(id);
            if (l == null) {
                outcomes.add(new Outcome(id, "", Result.UNKNOWN, Set.of()));
                continue;
            }
            Verdict verdict = verdicts.get(id);
            Result result;
            if (reviewOf(actor, l.accountId()) != null) {
                result = Result.REVIEW;
            } else if (!asFamily && families() != null && families().memberOf(l)) {
                result = Result.FAMILY;
            } else if (!access.canEdit(actor, l.accountId(), l.ownerAccountId())) {
                result = Result.FORBIDDEN;
            } else if (l.status() != ListingStatus.DRAFT) {
                result = Result.NOT_DRAFT;
            } else if (verdict.mandatoryBlock() || !verdict.mayGo() && !open) {
                result = Result.BLOCKED;
            } else if (!verdict.mayGo() && !access.canOpenGate(actor, l.accountId())) {
                // the person may open a gate somewhere, not in this listing's project
                result = Result.FORBIDDEN;
            } else if (listings.changeStatus(actor.clientId(), id, ListingStatus.READY_TO_EXPORT, l.version(), actor.accountId())) {
                result = Result.MOVED;
                if (!verdict.mayGo()) {
                    overrides.add(actor.clientId(), id, actor.accountId(), why, l.contentHash(), verdict.state(),
                            verdict.blocks().stream().map(Block::name).collect(Collectors.joining(",")));
                    result = Result.MOVED_OPENED;
                }
            } else {
                result = Result.CONFLICT;
            }
            outcomes.add(new Outcome(id, l.sku(), result, verdict.blocks()));
        }
        outcomes.sort(Comparator.comparing(Outcome::sku));
        log.info("Workspace status change by account {} of client {}: {} listings asked, {} moved", actor.accountId(), actor.clientId(),
                wanted.size(), outcomes.stream().filter(o -> o.result() == Result.MOVED || o.result() == Result.MOVED_OPENED).count());
        return outcomes;
    }

    /**
     * Sends a listing that is ready, exported or live back to a draft (a person's choice, never a gate): the way to export a listing again or
     * to change one that is live (ADR-063 §7). Only a listing the actor may change; the change is a STATUS entry of its history.
     */
    @Transactional
    public boolean markDraft(Actor actor, UUID id) {
        Listing l = access.listing(actor, id).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (!access.canEdit(actor, l.accountId(), l.ownerAccountId())) {
            throw new WorkspaceException("forbidden");
        }
        ReviewHooks review = reviewOf(actor, l.accountId());
        if (review != null) {
            // the review writes the statuses of a reviewed project: a set that waits is taken back, and the whole set moves
            return review.toDraft(actor, l) > 0;
        }
        boolean moved = l.status() != ListingStatus.DRAFT && listings.changeStatus(actor.clientId(), id, ListingStatus.DRAFT, l.version(), actor.accountId());
        if (moved && families() != null && families().memberOf(l)) {
            // a family is a draft as a whole (ADR-069): the others follow
            families().followDraft(actor, l, true, null);
        }
        return moved;
    }
}
