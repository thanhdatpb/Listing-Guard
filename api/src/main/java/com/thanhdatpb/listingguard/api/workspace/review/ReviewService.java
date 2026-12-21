package com.thanhdatpb.listingguard.api.workspace.review;

import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Verdict;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceOverrides;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Blocker;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Comment;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.NoticeKind;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Outcome;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Round;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Rows;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Unit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What people do in the review (ADR-072): send a set, approve it or send it back, write and answer comments, keep sentences of a project. Who may do each is asked of
 * {@link WorkspaceAccess}, the gate of {@link ListingStatusService}, and every status is written by {@link ReviewTransitions}. An approval is of the rows the reviewer
 * saw, as they saw them: it names each by the hash of its content, and anything that changed meanwhile makes the whole approval stale and writes nothing. Nothing a
 * person wrote and no cell of a listing is ever written to a log.
 */
@Service
@ReviewEnabled
public class ReviewService {

    private static final Logger log = LoggerFactory.getLogger(ReviewService.class);
    public static final int COMMENT_MAX = 2_000;
    public static final int TEMPLATE_MAX = 500;
    /** The most units one request sends or approves. */
    public static final int BATCH_MAX = 200;

    /** What sending one unit to review came to. */
    public enum SubmitResult {
        SENT, SENT_OPENED, BLOCKED, NOTHING, WAITING, FORBIDDEN, ORPHAN, NOT_REQUIRED, CONFLICT, UNKNOWN
    }

    public record SubmitOutcome(UUID rootId, String sku, SubmitResult result, int rows, List<Blocker> blockers) {

        public boolean sent() {
            return result == SubmitResult.SENT || result == SubmitResult.SENT_OPENED;
        }
    }

    /** An approval: the rows it approved, or what the gate holds back (nothing was written then). */
    public record Approval(int rows, List<Blocker> blockers) {

        public boolean done() {
            return blockers.isEmpty();
        }
    }

    /** One line of a bulk approval, as the queue showed it. */
    public record BulkItem(UUID rootId, UUID roundId, String fingerprint) {
    }

    public enum BulkResult {
        APPROVED, NOT_CLEAN, CHANGED, SELF, FORBIDDEN
    }

    public record BulkOutcome(UUID rootId, String sku, BulkResult result, int rows) {
    }

    /** The set changed, or stopped waiting, after the reviewer opened it: nothing was written, the page has to be read again. */
    public static final class Stale extends RuntimeException {

        /** The code of this refusal, for who has to answer with it. */
        public static final String CODE = "review.stale";

        public Stale() {
            super(CODE, null, false, false);
        }
    }

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final WorkspaceOverrides overrides;
    private final ListingStatusService gate;
    private final ReviewTransitions transitions;
    private final ReviewStore store;
    private final ObjectProvider<AuditStore> audits;
    private final TransactionTemplate transaction;

    public ReviewService(WorkspaceAccess access, WorkspaceListings listings, WorkspaceTemplates templates, WorkspaceOverrides overrides, ListingStatusService gate,
                         ReviewTransitions transitions, ReviewStore store, ObjectProvider<AuditStore> audits, PlatformTransactionManager manager) {
        this.access = access;
        this.listings = listings;
        this.templates = templates;
        this.overrides = overrides;
        this.gate = gate;
        this.transitions = transitions;
        this.store = store;
        this.audits = audits;
        this.transaction = new TransactionTemplate(manager);
    }

    // ------------------------------------------------------------------ who

    private Listing visible(Actor actor, UUID listingId) {
        return access.listing(actor, listingId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
    }

    private Unit unit(Listing listing) {
        return transitions.unitOf(listing).orElseThrow(() -> new WorkspaceException("listing.unknown"));
    }

    private UUID projectOf(Actor actor, UUID accountId) {
        return access.projects().projectOfAccount(actor, accountId);
    }

    /** Whether the person reviews the listings of this account (a reviewer, a lead, an OWNER). */
    public boolean mayReview(Actor actor, UUID accountId) {
        return access.can(actor, Operation.REVIEW, accountId, null);
    }

    public boolean mayInvestigate(Actor actor, UUID accountId) {
        return mayReview(actor, accountId) || access.can(actor, Operation.INVESTIGATE_TRADEMARK, accountId, null);
    }

    /** Whether the person may send this unit and take it back: who may change its root row. */
    public boolean maySend(Actor actor, Unit unit) {
        return !unit.orphan() && access.canEdit(actor, unit.accountId(), unit.root().ownerAccountId());
    }

    /** A unit is the person's own when they are responsible for it or sent it; they approve it only where the project lets people approve their own. */
    public boolean own(Actor actor, Unit unit, Round round) {
        return unit.root() != null && Objects.equals(unit.root().ownerAccountId(), actor.accountId())
                || round != null && Objects.equals(round.submittedBy(), actor.accountId());
    }

    public boolean selfApproveAllowed(Actor actor, UUID accountId) {
        return "true".equals(access.projects().storedSettings(actor, projectOf(actor, accountId)).get(ProjectSettings.REVIEW_SELF_APPROVE));
    }

    // ------------------------------------------------------------------ send

    /**
     * Sends each unit these listings are in, each on its own: one that the gate holds back stays as it is and says which rows and why, and does not stop the others.
     * {@code open}: a lead or an OWNER opens the block with a reason, which is kept for exactly the rows that need it (ADR-062).
     */
    public List<SubmitOutcome> send(Actor actor, List<UUID> listingIds, boolean open, String reason) {
        String why = openReason(actor, open, reason);
        if (listingIds.size() > BATCH_MAX * 66) {
            throw new WorkspaceException("review.too_many");
        }
        List<SubmitOutcome> outcomes = new ArrayList<>();
        Set<UUID> done = new LinkedHashSet<>();
        for (UUID id : new LinkedHashSet<>(listingIds)) {
            if (done.contains(id)) {
                continue;
            }
            try {
                outcomes.add(transaction.execute(status -> sendOne(actor, id, open, why, done)));
            } catch (ListingEditor.VersionConflict e) {
                outcomes.add(new SubmitOutcome(id, e.current().sku(), SubmitResult.CONFLICT, 0, List.of()));
            }
            if (done.size() > BATCH_MAX * 66) {
                break;
            }
        }
        return outcomes;
    }

    private String openReason(Actor actor, boolean open, String reason) {
        String why = reason == null ? "" : reason.strip();
        if (open) {
            if (!access.projects().canAnywhere(actor, Operation.OPEN_GATE)) {
                throw new WorkspaceException("review.open.lead");
            }
            if (why.isEmpty() || why.codePointCount(0, why.length()) > WorkspaceOverrides.REASON_MAX) {
                throw new WorkspaceException("status.open.reason");
            }
        }
        return why;
    }

    private SubmitOutcome sendOne(Actor actor, UUID id, boolean open, String why, Set<UUID> done) {
        Listing asked = access.listing(actor, id).orElse(null);
        if (asked == null) {
            return new SubmitOutcome(id, "", SubmitResult.UNKNOWN, 0, List.of());
        }
        if (!transitions.required(actor, asked.accountId())) {
            return new SubmitOutcome(id, asked.sku(), SubmitResult.NOT_REQUIRED, 0, List.of());
        }
        listings.lockAccount(asked.accountId());
        Unit unit = unit(asked);
        unit.members().forEach(m -> done.add(m.id()));
        if (unit.orphan()) {
            return new SubmitOutcome(unit.rootId(), unit.key(), SubmitResult.ORPHAN, 0, List.of());
        }
        String sku = unit.root().sku();
        if (!maySend(actor, unit)) {
            return new SubmitOutcome(unit.rootId(), sku, SubmitResult.FORBIDDEN, 0, List.of());
        }
        if (unit.root().status() == ListingStatus.IN_REVIEW) {
            return new SubmitOutcome(unit.rootId(), sku, SubmitResult.WAITING, 0, List.of());
        }
        Rows rows = Rows.of(unit.members(), transitions.states(actor.clientId(), unit.members()));
        List<Listing> waiting = rows.unapproved();
        if (waiting.isEmpty()) {
            return new SubmitOutcome(unit.rootId(), sku, SubmitResult.NOTHING, 0, List.of());
        }
        // the gate is asked of the rows to be approved only: a stopped child and a row approved as it is are not in them (ADR-072 §3)
        gate.lockTrademarkPolicies(actor.clientId(), List.of(unit.accountId()));
        Map<UUID, Verdict> verdicts = gate.verdictsOf(actor.clientId(), waiting);
        // a design confirmation is the reviewer's to give, on the set that waits (ADR-107): it does not keep the set from being sent
        List<Blocker> blockers = blockers(waiting, verdicts).stream().filter(b -> !b.verdict().mayBeSent()).toList();
        if (!blockers.isEmpty() && (!open || blockers.stream().anyMatch(b -> b.verdict().mandatoryBlockToSend())
                || !access.canOpenGate(actor, unit.accountId()))) {
            return new SubmitOutcome(unit.rootId(), sku, SubmitResult.BLOCKED, waiting.size(), blockers);
        }
        keepReasons(actor, blockers, waiting, why);
        UUID project = projectOf(actor, unit.accountId());
        store.startRound(actor.clientId(), project, unit.accountId(), unit.rootId(), unit.root().status().name(), actor.accountId(), rows.fresh().size(),
                rows.changed().size());
        transitions.move(actor, unit, ListingStatus.IN_REVIEW, null);
        log.info("Review: unit {} of client {} sent by account {}: {} row(s) to approve", unit.rootId(), actor.clientId(), actor.accountId(), waiting.size());
        return new SubmitOutcome(unit.rootId(), sku, blockers.isEmpty() ? SubmitResult.SENT : SubmitResult.SENT_OPENED, waiting.size(), blockers);
    }

    private static List<Blocker> blockers(List<Listing> rows, Map<UUID, Verdict> verdicts) {
        return rows.stream().filter(l -> !verdicts.get(l.id()).mayGo()).map(l -> new Blocker(l.id(), l.sku(), verdicts.get(l.id()))).toList();
    }

    private static boolean hasMandatoryBlock(List<Blocker> blockers) {
        return blockers.stream().anyMatch(blocker -> blocker.verdict().mandatoryBlock());
    }

    private void keepReasons(Actor actor, List<Blocker> blockers, List<Listing> rows, String why) {
        for (Blocker blocker : blockers) {
            Listing row = rows.stream().filter(l -> l.id().equals(blocker.listingId())).findFirst().orElseThrow();
            overrides.add(actor.clientId(), row.id(), actor.accountId(), why, row.contentHash(), blocker.verdict().state(),
                    blocker.verdict().blocks().stream().map(Enum::name).collect(Collectors.joining(",")));
        }
    }

    // ------------------------------------------------------------------ approve

    /**
     * Approves exactly the rows the reviewer saw, {@code seen} being the content hash of each as the page showed it.
     *
     * @throws Stale              the set does not wait in this round any more, or the rows to approve or their content are not the ones seen
     * @throws WorkspaceException {@code forbidden}, {@code review.self}, {@code review.open.lead}, {@code status.open.reason}
     */
    @Transactional
    public Approval approve(Actor actor, UUID rootId, UUID roundId, Map<UUID, String> seen, boolean open, String reason) {
        String why = openReason(actor, open, reason);
        Listing asked = reviewable(actor, rootId);
        listings.lockAccount(asked.accountId());
        Unit unit = unit(asked);
        Round round = waitingRound(actor, unit, roundId);
        if (own(actor, unit, round) && !selfApproveAllowed(actor, unit.accountId())) {
            throw new WorkspaceException("review.self");
        }
        Rows rows = Rows.of(unit.members(), transitions.states(actor.clientId(), unit.members()));
        if (!rows.unapprovedHashes().equals(seen)) {
            throw new Stale();
        }
        List<Listing> waiting = rows.unapproved();
        // the gate again: a rule or a template may have changed since the set was sent, and what is approved must be able to leave
        gate.lockTrademarkPolicies(actor.clientId(), List.of(unit.accountId()));
        List<Blocker> blockers = blockers(waiting, gate.verdictsOf(actor.clientId(), waiting));
        if (!blockers.isEmpty()) {
            if (!open || hasMandatoryBlock(blockers) || !access.canOpenGate(actor, unit.accountId())) {
                return new Approval(0, blockers);
            }
            keepReasons(actor, blockers, waiting, why);
        }
        write(actor, unit, round, waiting, false);
        return new Approval(waiting.size(), List.of());
    }

    private void write(Actor actor, Unit unit, Round round, List<Listing> waiting, boolean bulk) {
        for (Listing row : waiting) {
            if (!store.approve(actor.clientId(), row.id(), row.contentHash(), actor.accountId())) {
                throw new Stale();
            }
        }
        store.resolveAll(actor.clientId(), unit.rootId(), actor.accountId());
        if (!store.decide(actor.clientId(), round.id(), Outcome.APPROVED, actor.accountId(), waiting.size(), bulk)) {
            throw new Stale();
        }
        transitions.move(actor, unit, ListingStatus.APPROVED, null);
        store.notify(actor.clientId(), sellers(actor, unit, round), round.projectId(), unit.rootId(), NoticeKind.APPROVED, actor.accountId(), waiting.size(), 0);
        log.info("Review: unit {} of client {} approved by account {}: {} row(s)", unit.rootId(), actor.clientId(), actor.accountId(), waiting.size());
    }

    /** Who is told how a review ended: the person responsible for the unit and the person who sent it, not the one who decided. */
    private static Set<UUID> sellers(Actor actor, Unit unit, Round round) {
        Set<UUID> told = new LinkedHashSet<>();
        if (unit.root().ownerAccountId() != null) {
            told.add(unit.root().ownerAccountId());
        }
        if (round.submittedBy() != null) {
            told.add(round.submittedBy());
        }
        told.remove(actor.accountId());
        return told;
    }

    private Listing reviewable(Actor actor, UUID rootId) {
        Listing listing = visible(actor, rootId);
        if (!mayReview(actor, listing.accountId())) {
            throw new WorkspaceException("forbidden");
        }
        return listing;
    }

    private Round waitingRound(Actor actor, Unit unit, UUID roundId) {
        Round round = unit.orphan() ? null : store.pending(actor.clientId(), unit.rootId()).orElse(null);
        if (round == null || !round.id().equals(roundId) || unit.root().status() != ListingStatus.IN_REVIEW) {
            throw new Stale();
        }
        return round;
    }

    /**
     * Approves from the queue, each unit on its own and only a clean one: every row to approve has a result of its text with no error, warning or new risk, the gate
     * holds nothing back, no comment is open, it is not the person's own, and it is still what the queue showed.
     */
    public List<BulkOutcome> approveClean(Actor actor, List<BulkItem> items) {
        if (items.size() > BATCH_MAX) {
            throw new WorkspaceException("review.too_many");
        }
        List<BulkOutcome> outcomes = new ArrayList<>();
        for (BulkItem item : items) {
            try {
                outcomes.add(transaction.execute(status -> approveOne(actor, item)));
            } catch (Stale | ListingEditor.VersionConflict e) {
                outcomes.add(new BulkOutcome(item.rootId(), "", BulkResult.CHANGED, 0));
            }
        }
        return outcomes;
    }

    private BulkOutcome approveOne(Actor actor, BulkItem item) {
        Listing asked = access.listing(actor, item.rootId()).orElse(null);
        if (asked == null || !mayReview(actor, asked.accountId())) {
            return new BulkOutcome(item.rootId(), asked == null ? "" : asked.sku(), BulkResult.FORBIDDEN, 0);
        }
        listings.lockAccount(asked.accountId());
        Unit unit = unit(asked);
        Round round = waitingRound(actor, unit, item.roundId());
        String sku = unit.root().sku();
        if (own(actor, unit, round) && !selfApproveAllowed(actor, unit.accountId())) {
            return new BulkOutcome(unit.rootId(), sku, BulkResult.SELF, 0);
        }
        Rows rows = Rows.of(unit.members(), transitions.states(actor.clientId(), unit.members()));
        if (!ReviewModels.fingerprint(rows.unapprovedHashes()).equals(item.fingerprint())) {
            return new BulkOutcome(unit.rootId(), sku, BulkResult.CHANGED, 0);
        }
        gate.lockTrademarkPolicies(actor.clientId(), List.of(unit.accountId()));
        if (!clean(actor, unit, rows.unapproved())) {
            return new BulkOutcome(unit.rootId(), sku, BulkResult.NOT_CLEAN, 0);
        }
        write(actor, unit, round, rows.unapproved(), true);
        return new BulkOutcome(unit.rootId(), sku, BulkResult.APPROVED, rows.unapproved().size());
    }

    private boolean clean(Actor actor, Unit unit, List<Listing> rows) {
        AuditStore results = audits.getIfAvailable();
        if (results == null || store.openComments(actor.clientId(), unit.rootId()) > 0) {
            return false;
        }
        Map<UUID, StoredAudit> stored = results.audits(actor.clientId(), rows.stream().map(Listing::id).toList());
        Map<UUID, Verdict> verdicts = gate.verdictsOf(actor.clientId(), rows);
        return rows.stream().allMatch(row -> {
            StoredAudit a = stored.get(row.id());
            Verdict verdict = verdicts.get(row.id());
            return a != null && a.errorCount() + a.warningCount() + a.newCount() == 0 && verdict.blocks().isEmpty()
                    && !"STALE".equals(verdict.state()) && !"NONE".equals(verdict.state());
        });
    }

    // ------------------------------------------------------------------ send back

    /**
     * "Needs changes": the set goes back to the seller. It takes at least one comment written in this round; {@code note}, when it is not blank, is written as a
     * comment about the whole set first.
     *
     * @return the number of comments of the round
     */
    @Transactional
    public int requestChanges(Actor actor, UUID rootId, UUID roundId, String note) {
        Listing asked = visible(actor, rootId);
        if (!mayInvestigate(actor, asked.accountId())) {
            throw new WorkspaceException("forbidden");
        }
        listings.lockAccount(asked.accountId());
        Unit unit = unit(asked);
        Round round = waitingRound(actor, unit, roundId);
        if (note != null && !note.isBlank()) {
            store.addComment(actor.clientId(), round.projectId(), unit.rootId(), null, null, round.id(), null, actor.accountId(), text(note, COMMENT_MAX), null);
        }
        int comments = store.openCommentsOfRound(actor.clientId(), round.id());
        if (comments == 0) {
            throw new WorkspaceException("review.comment.required");
        }
        if (!store.decide(actor.clientId(), round.id(), Outcome.CHANGES_REQUESTED, actor.accountId(), 0, false)) {
            throw new Stale();
        }
        transitions.move(actor, unit, ListingStatus.CHANGES_REQUESTED, null);
        store.notify(actor.clientId(), sellers(actor, unit, round), round.projectId(), unit.rootId(), NoticeKind.CHANGES_REQUESTED, actor.accountId(),
                round.rowsNew() + round.rowsChanged(), comments);
        log.info("Review: unit {} of client {} sent back by account {} with {} comment(s)", unit.rootId(), actor.clientId(), actor.accountId(), comments);
        return comments;
    }

    /** Takes a unit back from the review (or a reviewed one back to a draft), by who may send it. */
    @Transactional
    public int withdraw(Actor actor, UUID rootId) {
        Listing asked = visible(actor, rootId);
        if (!maySend(actor, unit(asked))) {
            throw new WorkspaceException("forbidden");
        }
        return transitions.toDraft(actor, asked);
    }

    // ------------------------------------------------------------------ comments

    /**
     * A comment about the set, about a row of it, or about one cell, by who reviews; or an answer to one, by who reviews or may change the set.
     *
     * @throws WorkspaceException {@code review.comment.body}, {@code review.comment.place}, {@code forbidden}
     */
    @Transactional
    public UUID comment(Actor actor, UUID rootId, UUID listingId, String columnKey, String body, UUID replyTo) {
        Listing asked = visible(actor, rootId);
        Unit unit = unit(asked);
        if (!transitions.required(actor, unit.accountId())) {
            throw new WorkspaceException("review.off");
        }
        boolean reviews = mayInvestigate(actor, unit.accountId());
        String words = text(body, COMMENT_MAX);
        UUID round = store.pending(actor.clientId(), unit.rootId()).map(Round::id).orElse(null);
        if (round == null && !mayReview(actor, unit.accountId()) && !maySend(actor, unit)) {
            throw new Stale();
        }
        UUID project = projectOf(actor, unit.accountId());
        if (replyTo != null) {
            Comment parent = commentOf(actor, unit, replyTo);
            if (!reviews && !maySend(actor, unit)) {
                throw new WorkspaceException("forbidden");
            }
            if (parent.replyTo() != null) {
                throw new WorkspaceException("review.comment.place");
            }
            return store.addComment(actor.clientId(), project, unit.rootId(), parent.listingId(), parent.columnKey(), round, parent.id(), actor.accountId(), words, null);
        }
        if (!reviews) {
            throw new WorkspaceException("forbidden");
        }
        Long version = null;
        String column = columnKey == null || columnKey.isBlank() ? null : columnKey;
        if (listingId != null) {
            Listing member = unit.member(listingId);
            if (member == null) {
                throw new WorkspaceException("review.comment.place");
            }
            version = member.version();
            if (column != null && !member.data().containsKey(column) && templates.find(actor.clientId(), member.templateId())
                    .map(t -> t.columns().stream().noneMatch(c -> c.key().equals(columnKey))).orElse(true)) {
                throw new WorkspaceException("review.comment.place");
            }
        } else if (column != null) {
            throw new WorkspaceException("review.comment.place");
        }
        return store.addComment(actor.clientId(), project, unit.rootId(), listingId, column, round, null, actor.accountId(), words, version);
    }

    /** Marks a comment as dealt with (the seller says "fixed"), or opens it again. */
    @Transactional
    public void resolve(Actor actor, UUID rootId, UUID commentId, boolean resolved) {
        Unit unit = unit(visible(actor, rootId));
        Comment comment = commentOf(actor, unit, commentId);
        if (!mayReview(actor, unit.accountId()) && !maySend(actor, unit)) {
            throw new WorkspaceException("forbidden");
        }
        store.resolve(actor.clientId(), comment.id(), resolved, actor.accountId());
    }

    private Comment commentOf(Actor actor, Unit unit, UUID commentId) {
        return store.comment(actor.clientId(), commentId).filter(c -> c.rootListingId().equals(unit.rootId()))
                .orElseThrow(() -> new WorkspaceException("review.comment.unknown"));
    }

    private static String text(String body, int max) {
        String clean = body == null ? "" : body.replace("\r\n", "\n").strip();
        if (clean.isEmpty() || clean.codePointCount(0, clean.length()) > max) {
            throw new WorkspaceException("review.comment.body");
        }
        return clean;
    }

    // ------------------------------------------------------------------ the sentences of a project

    @Transactional
    public UUID addSentence(Actor actor, UUID projectId, String body) {
        project(actor, projectId, Operation.REVIEW);
        return store.addTemplate(actor.clientId(), projectId, text(body, TEMPLATE_MAX), actor.accountId());
    }

    @Transactional
    public void changeSentence(Actor actor, UUID id, String body) {
        sentence(actor, id);
        store.updateTemplate(actor.clientId(), id, text(body, TEMPLATE_MAX));
    }

    @Transactional
    public void removeSentence(Actor actor, UUID id) {
        sentence(actor, id);
        store.deleteTemplate(actor.clientId(), id);
    }

    private void sentence(Actor actor, UUID id) {
        ReviewModels.Template found = store.template(actor.clientId(), id).orElseThrow(() -> new WorkspaceException("review.template.unknown"));
        project(actor, found.projectId(), Operation.MANAGE_REVIEW);
    }

    private void project(Actor actor, UUID projectId, Operation operation) {
        var rules = access.projects();
        if (!rules.canView(actor, projectId)) {
            throw new WorkspaceException("review.template.unknown");
        }
        if (!rules.can(actor, operation, projectId, null)) {
            throw new WorkspaceException("forbidden");
        }
    }
}
