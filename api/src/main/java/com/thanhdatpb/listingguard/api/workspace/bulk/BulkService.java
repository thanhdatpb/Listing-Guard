package com.thanhdatpb.listingguard.api.workspace.bulk;

import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingHistory;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceEvents;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.PlanRow;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.RowStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.FamilyConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowFailure;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowInput;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.SaveResult;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import com.thanhdatpb.listingguard.api.workspace.family.WorkspaceFamilies;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Applies a bulk fix as its preview showed it, and undoes it (ADR-073 §6). Each set is one transaction, written through the services that already write it
 * ({@link FamilyService#save} for a set, {@link ListingEditor#save} for a listing on its own): the account's lock, the optimistic version, the history, the
 * statuses of the review. A listing whose content changed after the preview is left as it is and said; a set the person may not change is left out. The audit is
 * told once for each set, in the queue. An undo puts back the version from before the run, as a new version, only where nobody changed the content since. The
 * log carries ids and counts, never a cell or a phrase.
 */
@Service
@QueueEnabled
public class BulkService {

    private static final Logger log = LoggerFactory.getLogger(BulkService.class);

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final ListingEditor editor;
    private final ListingHistory history;
    private final FamilyService families;
    private final WorkspaceFamilies familyStore;
    private final ReviewTransitions transitions;
    private final BulkRunStore runs;
    private final QueueService queue;
    private final QueueProperties properties;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public BulkService(WorkspaceAccess access, WorkspaceListings listings, ListingEditor editor, ListingHistory history, FamilyService families,
                       WorkspaceFamilies familyStore, ReviewTransitions transitions, BulkRunStore runs, QueueService queue, QueueProperties properties,
                       ApplicationEventPublisher events, Clock clock, PlatformTransactionManager manager) {
        this.access = access;
        this.listings = listings;
        this.editor = editor;
        this.history = history;
        this.families = families;
        this.familyStore = familyStore;
        this.transitions = transitions;
        this.runs = runs;
        this.queue = queue;
        this.properties = properties;
        this.events = events;
        this.clock = clock;
        this.transaction = new TransactionTemplate(manager);
    }

    // ------------------------------------------------------------------ apply

    /**
     * Applies the rows of a made preview that the person left chosen. A preview is applied once.
     *
     * @throws WorkspaceException {@code bulk.not_ready}, {@code bulk.nothing}, {@code bulk.applied}, {@code listing.unknown} for a project the person cannot see
     */
    public UUID apply(Actor actor, PreviewJobs.Job job) {
        BulkModels.Plan plan = job.plan();
        if (job.state() != PreviewJobs.State.DONE || plan == null) {
            throw new WorkspaceException("bulk.not_ready");
        }
        UUID projectId = plan.request().projectId();
        if (!access.projects().canView(actor, projectId)) {
            throw new WorkspaceException("listing.unknown");
        }
        List<PlanRow> chosen = plan.chosen(job.excluded());
        if (chosen.isEmpty()) {
            throw new WorkspaceException("bulk.nothing");
        }
        UUID runId = UUID.randomUUID();
        if (!job.claim(runId)) {
            throw new WorkspaceException("bulk.applied");
        }
        try {
            transaction.executeWithoutResult(status -> {
                runs.create(actor.clientId(), runId, projectId, plan.request().spec(), plan.request().groupKey(), actor.accountId(),
                        clock.instant().plus(properties.undoWindow()));
                // what the preview already said it would leave alone is part of what the run came to
                plan.rows().stream().filter(row -> row.status() == RowStatus.FORBIDDEN).forEach(row -> runs.skipped(actor.clientId(), runId, row.listingId(),
                        row.rootId(), "FORBIDDEN"));
                plan.rows().stream().filter(row -> row.status() == RowStatus.INVALID).forEach(row -> runs.skipped(actor.clientId(), runId, row.listingId(),
                        row.rootId(), "INVALID"));
            });
        } catch (RuntimeException e) {
            job.release();
            throw e;
        }
        Map<String, List<PlanRow>> units = chosen.stream().collect(Collectors.groupingBy(PlanRow::unit, LinkedHashMap::new, Collectors.toList()));
        for (List<PlanRow> rows : units.values()) {
            try {
                transaction.executeWithoutResult(status -> applySet(actor, runId, rows));
            } catch (ListingEditor.VersionConflict | FamilyConflict e) {
                skipAll(actor, runId, rows, "CONFLICT");
            } catch (RowFailure e) {
                skipAll(actor, runId, rows, "INVALID");
            } catch (WorkspaceException e) {
                skipAll(actor, runId, rows, "forbidden".equals(e.code()) ? "FORBIDDEN" : "INVALID");
            }
        }
        transaction.executeWithoutResult(status -> runs.finish(actor.clientId(), runId));
        queue.forgetCounts();
        BulkRunStore.Run run = runs.find(actor.clientId(), runId).orElseThrow();
        log.info("Bulk run {} of client {} by account {}: {} set(s), {} listing(s) written, {} left alone", runId, actor.clientId(), actor.accountId(), run.sets(),
                run.rows(), run.skipped());
        return runId;
    }

    private void skipAll(Actor actor, UUID runId, List<PlanRow> rows, String reason) {
        transaction.executeWithoutResult(status -> rows.forEach(row -> runs.skipped(actor.clientId(), runId, row.listingId(), row.rootId(), reason)));
    }

    private void applySet(Actor actor, UUID runId, List<PlanRow> rows) {
        UUID clientId = actor.clientId();
        UUID accountId = rows.get(0).accountId();
        listings.lockAccount(accountId);
        Map<UUID, Listing> now = listings.findMany(clientId, rows.stream().map(PlanRow::listingId).toList());
        List<PlanRow> fresh = new ArrayList<>();
        for (PlanRow row : rows) {
            Listing listing = now.get(row.listingId());
            if (listing == null) {
                runs.skipped(clientId, runId, row.listingId(), row.rootId(), "GONE");
            } else if (!listing.contentHash().equals(row.contentHash())) {
                // someone changed it after the preview: it is not written over
                runs.skipped(clientId, runId, row.listingId(), row.rootId(), "STALE");
            } else {
                fresh.add(row);
            }
        }
        if (fresh.isEmpty()) {
            return;
        }
        Listing first = now.get(fresh.get(0).listingId());
        Unit unit = transitions.unitOf(first).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        UUID owner = unit.root() == null ? first.ownerAccountId() : unit.root().ownerAccountId();
        if (!access.canEdit(actor, accountId, owner)) {
            fresh.forEach(row -> runs.skipped(clientId, runId, row.listingId(), unit.rootId(), "FORBIDDEN"));
            return;
        }
        Map<UUID, Long> before = new LinkedHashMap<>();
        unit.members().forEach(member -> before.put(member.id(), member.version()));
        now.values().forEach(listing -> before.putIfAbsent(listing.id(), listing.version()));
        Optional<Family> family = families.familyOf(actor, first);
        if (family.isPresent()) {
            SaveResult saved = families.save(actor, family.get().rootId(),
                    fresh.stream().map(row -> new RowInput(row.listingId(), now.get(row.listingId()).version(), row.typed())).toList(), "BULK", false);
            if (saved.saveId() != null) {
                runs.saveOf(clientId, saved.saveId(), runId);
            }
        } else {
            for (PlanRow row : fresh) {
                editor.save(actor, row.listingId(), now.get(row.listingId()).version(), row.typed(), null, false);
            }
        }
        Map<UUID, Listing> after = listings.findMany(clientId, before.keySet());
        runs.tagHistory(clientId, runId, before);
        List<UUID> written = new ArrayList<>();
        for (PlanRow row : fresh) {
            Listing listing = after.get(row.listingId());
            if (listing == null || listing.contentHash().equals(row.contentHash())) {
                runs.skipped(clientId, runId, row.listingId(), unit.rootId(), "UNCHANGED");
                continue;
            }
            runs.changed(clientId, runId, row.listingId(), unit.rootId(), before.get(row.listingId()), listing.contentHash(),
                    row.result() == null ? "INCOMPLETE" : row.result().name(), row.errors(), row.warnings(), row.fresh().size());
            written.add(row.listingId());
        }
        if (!written.isEmpty()) {
            events.publishEvent(new WorkspaceEvents.ListingsChanged(clientId, accountId, written, actor.accountId()));
        }
    }

    // ------------------------------------------------------------------ a run

    /** A run the person may see: of a project they see; {@code listing.unknown} (a 404) otherwise. */
    public BulkRunStore.Run run(Actor actor, UUID runId) {
        BulkRunStore.Run run = runs.find(actor.clientId(), runId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (!access.projects().canView(actor, run.projectId())) {
            throw new WorkspaceException("listing.unknown");
        }
        return run;
    }

    public List<BulkRunStore.Row> rows(Actor actor, UUID runId) {
        run(actor, runId);
        return runs.rows(actor.clientId(), runId);
    }

    /** The person who made a run, a lead of its project or an OWNER may undo it, while its time lasts. */
    public boolean mayUndo(Actor actor, BulkRunStore.Run run) {
        return actor.accountId().equals(run.createdBy()) || queue.roleIn(actor, run.projectId()) == ProjectRole.LEAD;
    }

    public boolean undoable(BulkRunStore.Run run, Instant now) {
        return !run.undone() && run.rows() > 0 && !now.isAfter(run.undoUntil());
    }

    // ------------------------------------------------------------------ undo

    /**
     * Puts the listings of a run back as they were before it, where their content is still what the run wrote and the person may change their set; each set in a
     * transaction of its own. The version that was there stays in the history: the restore is a new version. A run is undone once.
     *
     * @throws WorkspaceException {@code forbidden}, {@code bulk.undone}, {@code bulk.expired}
     */
    public BulkRunStore.Run undo(Actor actor, UUID runId) {
        BulkRunStore.Run run = run(actor, runId);
        if (!mayUndo(actor, run)) {
            throw new WorkspaceException("forbidden");
        }
        if (run.undone()) {
            throw new WorkspaceException("bulk.undone");
        }
        if (clock.instant().isAfter(run.undoUntil())) {
            throw new WorkspaceException("bulk.expired");
        }
        Boolean claimed = transaction.execute(status -> runs.claimUndo(actor.clientId(), runId, actor.accountId()));
        if (!Boolean.TRUE.equals(claimed)) {
            throw new WorkspaceException("bulk.undone");
        }
        Map<UUID, List<BulkRunStore.Row>> sets = runs.rows(actor.clientId(), runId).stream()
                .filter(row -> BulkRunStore.CHANGED.equals(row.outcome()) && row.undoOutcome() == null)
                .collect(Collectors.groupingBy(BulkRunStore.Row::rootId, LinkedHashMap::new, Collectors.toList()));
        for (List<BulkRunStore.Row> set : sets.values()) {
            try {
                transaction.executeWithoutResult(status -> undoSet(actor, runId, set));
            } catch (ListingEditor.VersionConflict e) {
                markAll(actor, runId, set, "EDITED");
            } catch (WorkspaceException e) {
                markAll(actor, runId, set, "forbidden".equals(e.code()) ? "FORBIDDEN" : "EDITED");
            }
        }
        transaction.executeWithoutResult(status -> runs.restored(actor.clientId(), runId));
        queue.forgetCounts();
        BulkRunStore.Run done = runs.find(actor.clientId(), runId).orElseThrow();
        log.info("Bulk run {} of client {} undone by account {}: {} of {} listing(s) restored", runId, actor.clientId(), actor.accountId(), done.restored(),
                done.rows());
        return done;
    }

    private void markAll(Actor actor, UUID runId, List<BulkRunStore.Row> set, String outcome) {
        transaction.executeWithoutResult(status -> set.forEach(row -> runs.undoOutcome(actor.clientId(), runId, row.listingId(), outcome)));
    }

    private void undoSet(Actor actor, UUID runId, List<BulkRunStore.Row> set) {
        UUID clientId = actor.clientId();
        Map<UUID, Listing> found = listings.findMany(clientId, set.stream().map(BulkRunStore.Row::listingId).toList());
        if (found.isEmpty()) {
            set.forEach(row -> runs.undoOutcome(clientId, runId, row.listingId(), "GONE"));
            return;
        }
        UUID accountId = found.values().iterator().next().accountId();
        listings.lockAccount(accountId);
        Map<UUID, Listing> now = listings.findMany(clientId, set.stream().map(BulkRunStore.Row::listingId).toList());
        List<BulkRunStore.Row> restorable = new ArrayList<>();
        for (BulkRunStore.Row row : set) {
            Listing listing = now.get(row.listingId());
            if (listing == null) {
                runs.undoOutcome(clientId, runId, row.listingId(), "GONE");
            } else if (!listing.contentHash().equals(row.afterHash())) {
                runs.undoOutcome(clientId, runId, row.listingId(), "EDITED");
            } else if (history.snapshot(clientId, row.listingId(), row.beforeVersion()).isEmpty()) {
                runs.undoOutcome(clientId, runId, row.listingId(), "NO_VERSION");
            } else {
                restorable.add(row);
            }
        }
        if (restorable.isEmpty()) {
            return;
        }
        Listing first = now.get(restorable.get(0).listingId());
        Unit unit = transitions.unitOf(first).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        UUID owner = unit.root() == null ? first.ownerAccountId() : unit.root().ownerAccountId();
        if (!access.canEdit(actor, accountId, owner)) {
            restorable.forEach(row -> runs.undoOutcome(clientId, runId, row.listingId(), "FORBIDDEN"));
            return;
        }
        Map<UUID, Long> before = new LinkedHashMap<>();
        unit.members().forEach(member -> before.put(member.id(), member.version()));
        Optional<Family> family = families.familyOf(actor, first);
        UUID saveId = null;
        if (family.isPresent()) {
            saveId = familyStore.startSave(clientId, accountId, family.get().parentSku(), family.get().rootId(), "UNDO", null, actor.accountId());
            runs.saveOf(clientId, saveId, runId);
            prepareSet(actor, family.get(), saveId);
        }
        List<UUID> written = new ArrayList<>();
        for (BulkRunStore.Row row : restorable) {
            Listing current = listings.find(clientId, row.listingId()).orElseThrow(() -> new WorkspaceException("listing.unknown"));
            try {
                history.restore(actor, row.listingId(), row.beforeVersion(), current.version(), saveId, false);
                written.add(row.listingId());
            } catch (WorkspaceException e) {
                if (!"restore.same".equals(e.code())) {
                    throw e;
                }
            }
            runs.undoOutcome(clientId, runId, row.listingId(), "RESTORED");
        }
        if (saveId != null) {
            familyStore.finishSave(clientId, saveId, written.size(), Math.max(0, before.size() - written.size()));
        }
        runs.tagHistory(clientId, runId, before);
        if (!written.isEmpty()) {
            events.publishEvent(new WorkspaceEvents.ListingsChanged(clientId, accountId, written, actor.accountId()));
        }
    }

    /** What the save of a set does before it writes (ADR-069, ADR-072 §3): a set that waited is taken back, and one ready to export goes back to a draft whole. */
    private void prepareSet(Actor actor, Family family, UUID saveId) {
        List<Listing> members = family.members();
        if (queue.reviewRequired(actor, access.projects().projectOfAccount(actor, family.accountId())) && transitions.withdraw(actor, members.get(0), saveId)) {
            members = families.familyOf(actor, members.get(0)).orElseThrow().members();
        }
        for (Listing member : members) {
            if (member.status() == ListingStatus.READY_TO_EXPORT
                    && !listings.changeStatus(actor.clientId(), member.id(), ListingStatus.DRAFT, member.version(), actor.accountId(), saveId)) {
                throw new ListingEditor.VersionConflict(member);
            }
        }
    }
}
