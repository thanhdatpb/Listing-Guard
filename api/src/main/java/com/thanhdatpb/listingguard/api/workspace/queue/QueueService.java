package com.thanhdatpb.listingguard.api.workspace.queue;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The work queue (ADR-073): the groups of work of the projects a person works in, by what their role lets them see and do, in the order of risk
 * ({@link QueueScoring}). A group is made from the data as it is when it is read; nothing is kept. Who may see a project is asked of
 * {@link WorkspaceAccess}; giving a group to another person goes through the services that already give a set or a listing to a person, so the history says it.
 */
@Service
@QueueEnabled
public class QueueService {

    private static final Logger log = LoggerFactory.getLogger(QueueService.class);

    public static final String COMMENTS_KEY = "comments";
    public static final String WAITING_KEY = "waiting";
    public static final String CHANGES_KEY = "changes";
    public static final String EXPORT_KEY = "export";
    /** How far back the block of the changes of level that followed feedback looks. */
    public static final Duration CHANGE_WINDOW = Duration.ofDays(30);
    /** The most sets one "give to" moves. */
    public static final int ASSIGN_MAX = 200;

    private final QueueStore store;
    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final FamilyService families;
    private final AuditStore audits;
    private final QueueProperties properties;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final Map<UUID, Counted> badges = new ConcurrentHashMap<>();
    /**
     * Reads the review's sets beside the findings: the two statements the queue spends its time in, each on a connection of its own, and neither waits for the
     * other. With both threads busy the request that asks reads them one after the other itself, so nothing ever queues here.
     */
    private final ThreadPoolExecutor beside = new ThreadPoolExecutor(0, 2, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), task -> {
        Thread thread = new Thread(task, "queue-read");
        thread.setDaemon(true);
        return thread;
    }, new ThreadPoolExecutor.CallerRunsPolicy());

    private record Counted(int groups, Instant at) {
    }

    public QueueService(QueueStore store, WorkspaceAccess access, WorkspaceListings listings, FamilyService families, AuditStore audits, QueueProperties properties,
                        Clock clock, PlatformTransactionManager manager) {
        this.store = store;
        this.access = access;
        this.listings = listings;
        this.families = families;
        this.audits = audits;
        this.properties = properties;
        this.clock = clock;
        this.transaction = new TransactionTemplate(manager);
    }

    @PreDestroy
    void stop() {
        beside.shutdownNow();
    }

    // ------------------------------------------------------------------ who

    /** The role of the person in a project: an OWNER is a lead of every project; null for an ADMIN who is not in it. */
    public ProjectRole roleIn(Actor actor, UUID projectId) {
        return access.projects().roleIn(actor, projectId).orElse(null);
    }

    public boolean reviewRequired(Actor actor, UUID projectId) {
        return ReviewTransitions.requiredBy(access.projects().storedSettings(actor, projectId));
    }

    /** A seller starts with their own work; a lead, an OWNER, a reviewer and an ADMIN with the project's. */
    public boolean startsWithOwn(Actor actor, Collection<UUID> projectIds) {
        Set<ProjectRole> roles = projectIds.stream().map(id -> roleIn(actor, id)).collect(Collectors.toSet());
        return roles.contains(ProjectRole.SELLER) && !roles.contains(ProjectRole.LEAD);
    }

    /**
     * Whether the person may fix the listings of a project in bulk in the scope they look at: a lead or an OWNER anywhere in it, a seller only among their own work
     * (the whole project is for them to read). Each set is asked again when it is written.
     */
    public boolean mayFix(Actor actor, UUID projectId, boolean own) {
        ProjectRole role = roleIn(actor, projectId);
        if (role == null || role == ProjectRole.REVIEWER || role == ProjectRole.SELLER && !own) {
            return false;
        }
        return access.projects().can(actor, Operation.EDIT, projectId, actor.accountId());
    }

    /** Whether the person may give the work of a project to someone else. */
    public boolean mayAssign(Actor actor, UUID projectId) {
        return access.projects().can(actor, Operation.CHANGE_OWNER, projectId, null);
    }

    // ------------------------------------------------------------------ the groups

    /** The groups of work of these projects as this person sees them, the most urgent first. */
    public List<Group> groups(Actor actor, Collection<UUID> projectIds, boolean own) {
        return QueueModels.groups(visible(actor, units(actor, projectIds), own), clock.instant());
    }

    /** One group of one project, as this person sees it; empty when nothing of it is left. */
    public Optional<Group> group(Actor actor, UUID projectId, Kind kind, String key, boolean own) {
        List<Unit> found = kind.fixable() ? store.findingUnits(actor.clientId(), List.of(projectId), kind, key)
                : workflowUnits(actor, List.of(projectId)).stream().filter(unit -> unit.kind() == kind && unit.key().equals(key)).toList();
        return QueueModels.groups(visible(actor, found, own), clock.instant()).stream().findFirst();
    }

    /** The listings of a cause a bulk fix starts from, those of the person's own sets when {@code own}. */
    public List<QueueStore.HitListing> targets(Actor actor, UUID projectId, Kind kind, String key, boolean own) {
        if (!kind.fixable()) {
            return List.of();
        }
        return store.hitListings(actor.clientId(), projectId, kind, key).stream()
                .filter(hit -> !own || actor.accountId().equals(hit.rootOwnerId())).toList();
    }

    /**
     * One unit for each set under each cause, as this person may see them: the findings per set and the work of the review (ADR-085, the list of listings
     * says for each set what needs attention). Three statements, whatever the number of sets.
     */
    public List<Unit> setUnits(Actor actor, Collection<UUID> projectIds) {
        List<Unit> units = new ArrayList<>(store.findingUnits(actor.clientId(), projectIds));
        units.addAll(workflowUnits(actor, projectIds));
        return visible(actor, units, false);
    }

    /** The units of every group: those of the findings added up, however many sets there are; those of the review one per set. */
    private List<Unit> units(Actor actor, Collection<UUID> projectIds) {
        UUID clientId = actor.clientId();
        // only the statement runs beside: what a person may see is decided on this thread, where the request is
        CompletableFuture<List<QueueStore.Flow>> flows = CompletableFuture.supplyAsync(() -> store.flows(clientId, projectIds), beside);
        List<Unit> units = new ArrayList<>(store.findingSummary(clientId, projectIds));
        units.addAll(workflowUnits(actor, projectIds, joined(flows)));
        return units;
    }

    private static <T> T joined(CompletableFuture<T> read) {
        try {
            return read.join();
        } catch (CompletionException e) {
            // the failure of the statement, not the wrapper around it
            throw e.getCause() instanceof RuntimeException cause ? cause : e;
        }
    }

    /**
     * Every unit of work of one project, one for each set under each cause, as a lead of it sees them. For the counts of the dashboards (ADR-074), which are
     * made without a person: whoever shows them asks who may see the project.
     */
    public List<Unit> allUnits(UUID clientId, UUID projectId) {
        List<Unit> units = new ArrayList<>(store.findingUnits(clientId, List.of(projectId)));
        boolean reviewed = ReviewTransitions.requiredBy(store.settings(clientId, projectId));
        units.addAll(workflowUnits(clientId, List.of(projectId), store.flows(clientId, List.of(projectId)), id -> reviewed));
        return units;
    }

    /** A reviewer sees the comments and the sets that wait; "my work" is the work of the sets a person is responsible for. */
    private List<Unit> visible(Actor actor, List<Unit> units, boolean own) {
        Map<UUID, ProjectRole> roles = new HashMap<>();
        return units.stream().filter(unit -> {
            ProjectRole role = roles.computeIfAbsent(unit.projectId(), id -> roleIn(actor, id));
            if (role == ProjectRole.REVIEWER && !unit.kind().reviewerSees()) {
                return false;
            }
            return !own || actor.accountId().equals(unit.ownerId());
        }).toList();
    }

    /** The groups made of statuses and comments (ADR-073 §2). */
    private List<Unit> workflowUnits(Actor actor, Collection<UUID> projectIds) {
        return workflowUnits(actor, projectIds, store.flows(actor.clientId(), projectIds));
    }

    private List<Unit> workflowUnits(Actor actor, Collection<UUID> projectIds, List<QueueStore.Flow> flows) {
        return workflowUnits(actor.clientId(), projectIds, flows, id -> reviewRequired(actor, id));
    }

    private List<Unit> workflowUnits(UUID clientId, Collection<UUID> projectIds, List<QueueStore.Flow> flows, java.util.function.Predicate<UUID> reviewed) {
        List<Unit> units = new ArrayList<>();
        Map<UUID, QueueStore.Commented> commented = new LinkedHashMap<>();
        store.commented(clientId, projectIds).forEach(c -> commented.put(c.rootId(), c));
        for (QueueStore.Flow flow : flows) {
            if (reviewed.test(flow.projectId())) {
                if (flow.status() == ListingStatus.IN_REVIEW) {
                    units.add(unit(flow, Kind.WAITING, WAITING_KEY, Math.max(1, flow.unapproved()), flow.unapprovedChildren(), flow.sentAt(), 0));
                } else if (flow.status() == ListingStatus.CHANGES_REQUESTED) {
                    QueueStore.Commented comments = commented.remove(flow.rootId());
                    units.add(unit(flow, Kind.COMMENTS, COMMENTS_KEY, Math.max(1, flow.unapproved()), flow.unapprovedChildren(),
                            earliest(flow.sentBackAt(), comments == null ? null : comments.since()), comments == null ? 0 : comments.comments()));
                } else if (flow.status() == ListingStatus.APPROVED || flow.status() == ListingStatus.EXPORTED || flow.status() == ListingStatus.LIVE) {
                    if (flow.unapproved() > 0) {
                        units.add(unit(flow, Kind.CHANGES, CHANGES_KEY, flow.unapproved(), flow.unapprovedChildren(), flow.unapprovedSince(), 0));
                    }
                    if (flow.pending() > 0) {
                        units.add(unit(flow, Kind.EXPORT, EXPORT_KEY, flow.pending(), flow.pendingChildren(), flow.pendingSince(), 0));
                    }
                }
            } else if ((flow.status() == ListingStatus.READY_TO_EXPORT || flow.status() == ListingStatus.EXPORTED || flow.status() == ListingStatus.LIVE)
                    && flow.unexported() > 0) {
                units.add(unit(flow, Kind.EXPORT, EXPORT_KEY, flow.unexported(), flow.unexportedChildren(), flow.unexportedSince(), 0));
            }
        }
        // comments nobody resolved on a set that was not sent back (a draft, or one that waits again)
        for (QueueStore.Commented c : commented.values()) {
            units.add(new Unit(c.projectId(), Kind.COMMENTS, COMMENTS_KEY, c.accountId(), c.accountName(), c.marketplace(), c.family(), c.rootId(), c.family(),
                    c.status(), c.ownerId(), c.rows(), c.children(), false, 0, c.since(), null, null, null, null, null, null, c.comments()));
        }
        return units;
    }

    private static Unit unit(QueueStore.Flow flow, Kind kind, String key, int rows, int children, Instant since, int comments) {
        return new Unit(flow.projectId(), kind, key, flow.accountId(), flow.accountName(), flow.marketplace(), flow.family(), flow.rootId(), flow.family(),
                flow.status(), flow.ownerId(), rows, children, false, 0, since, null, null, null, null, null, null, comments);
    }

    private static Instant earliest(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        return b == null || a.isBefore(b) ? a : b;
    }

    // ------------------------------------------------------------------ the audit at work, and the changes that followed feedback

    /** How far the audits that wait or run in these projects are, and why the first of them runs; empty when none does. */
    public record Progress(String reason, int total, int processed) {
    }

    public Optional<Progress> progress(Actor actor, Collection<UUID> projectIds) {
        List<QueueStore.Running> running = store.running(actor.clientId(), projectIds);
        if (running.isEmpty()) {
            return Optional.empty();
        }
        // what changed for everyone says more than a save: a watchlist, a catalog or the rules
        String reason = running.stream().map(QueueStore.Running::reason).filter(r -> r.equals("WATCHLIST") || r.equals("CATALOG") || r.equals("RULESET")).findFirst()
                .orElse(running.get(0).reason());
        int total = running.stream().mapToInt(QueueStore.Running::total).sum();
        int done = running.stream().mapToInt(QueueStore.Running::processed).sum();
        return Optional.of(new Progress(reason, total, Math.min(done, total)));
    }

    public Instant lastAudited(Actor actor, Collection<UUID> projectIds) {
        return store.lastAudited(actor.clientId(), projectIds);
    }

    public List<QueueStore.RuleChange> ruleChanges(Actor actor, Collection<UUID> projectIds) {
        return store.ruleChanges(actor.clientId(), projectIds, actor.accountId(), clock.instant().minus(CHANGE_WINDOW), 10);
    }

    // ------------------------------------------------------------------ give a group, or part of it, to a person

    /** A set that was not given: its root and a code of why. */
    public record Refusal(UUID rootId, String sku, String code) {
    }

    public record Assigned(int sets, int rows, List<Refusal> refused) {
    }

    /**
     * Makes a person responsible for these sets of one project, each in a transaction of its own through the service that gives a set to a person
     * ({@link FamilyService#changeOwner}), or for a listing on its own through the change of the listing's person, so each history says it.
     */
    public Assigned assign(Actor actor, UUID projectId, List<UUID> rootIds, UUID ownerId) {
        if (!mayAssign(actor, projectId)) {
            throw new WorkspaceException("forbidden");
        }
        if (ownerId != null && !access.projects().mayBeResponsible(actor.clientId(), projectId, ownerId)) {
            throw new WorkspaceException("owner.unknown");
        }
        Set<UUID> wanted = new LinkedHashSet<>(rootIds);
        if (wanted.isEmpty()) {
            throw new WorkspaceException("queue.assign.empty");
        }
        if (wanted.size() > ASSIGN_MAX) {
            throw new WorkspaceException("queue.assign.too_many");
        }
        int sets = 0;
        int rows = 0;
        List<Refusal> refused = new ArrayList<>();
        for (UUID rootId : wanted) {
            Listing root = access.listing(actor, rootId).orElse(null);
            if (root == null || !projectId.equals(access.projects().projectOfAccount(actor, root.accountId()))) {
                refused.add(new Refusal(rootId, "", "listing.unknown"));
                continue;
            }
            try {
                int written;
                Optional<Family> family = families.familyOf(actor, root);
                if (family.isPresent()) {
                    written = families.changeOwner(actor, family.get().rootId(), ownerId);
                } else {
                    written = Objects.requireNonNull(transaction.execute(status -> giveListing(actor, root.accountId(), rootId, ownerId)));
                }
                if (written > 0) {
                    sets++;
                    rows += written;
                }
            } catch (ListingEditor.VersionConflict e) {
                refused.add(new Refusal(rootId, root.sku(), "conflict"));
            } catch (WorkspaceException e) {
                refused.add(new Refusal(rootId, root.sku(), e.code()));
            }
        }
        badges.clear();
        log.info("Queue of client {}: account {} gave {} set(s) of project {} to another person ({} listings, {} refused)", actor.clientId(), actor.accountId(), sets,
                projectId, rows, refused.size());
        return new Assigned(sets, rows, List.copyOf(refused));
    }

    private int giveListing(Actor actor, UUID accountId, UUID listingId, UUID ownerId) {
        listings.lockAccount(accountId);
        Listing now = access.listing(actor, listingId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (Objects.equals(now.ownerAccountId(), ownerId)) {
            return 0;
        }
        if (!listings.changeOwner(actor.clientId(), listingId, ownerId, now.version(), actor.accountId())) {
            throw new ListingEditor.VersionConflict(now);
        }
        return 1;
    }

    // ------------------------------------------------------------------ the count of the menu, and where the console opens

    /**
     * How many groups of work are open for this person in every project they see: those of the sets they are responsible for, and in a project they review the
     * comments and the sets that wait. Counted again at most every {@code badge-ttl}.
     */
    public int openFor(Actor actor) {
        Instant now = clock.instant();
        Counted kept = badges.get(actor.accountId());
        if (kept != null && Duration.between(kept.at(), now).compareTo(properties.badgeTtl()) < 0) {
            return kept.groups();
        }
        List<UUID> projects = access.projects().visibleProjects(actor).stream().map(Project::id).toList();
        Map<UUID, ProjectRole> roles = new HashMap<>();
        List<Unit> mine = visible(actor, units(actor, projects), false).stream().filter(unit -> {
            ProjectRole role = roles.computeIfAbsent(unit.projectId(), id -> roleIn(actor, id));
            return role == ProjectRole.REVIEWER || actor.accountId().equals(unit.ownerId());
        }).toList();
        int count = QueueModels.groups(mine, now).size();
        if (badges.size() > 10_000) {
            badges.clear();
        }
        badges.put(actor.accountId(), new Counted(count, now));
        return count;
    }

    /** Forgets what was counted, after something a person did here changed it. */
    public void forgetCounts() {
        badges.clear();
    }

    /** Whether a person who opens the console starts in the queue: one who sells in a project and leads none, unless they chose the home page (ADR-073 §9). */
    public boolean opensHere(Actor actor) {
        if (actor.role() != ConsoleRole.MEMBER) {
            return false;
        }
        if (store.startPage(actor.clientId(), actor.accountId()).map("HOME"::equals).orElse(false)) {
            return false;
        }
        return startsWithOwn(actor, access.projects().visibleProjects(actor).stream().map(Project::id).toList());
    }

    public String startPage(Actor actor) {
        return store.startPage(actor.clientId(), actor.accountId()).orElse("QUEUE");
    }

    public void chooseStartPage(Actor actor, String page) {
        store.putStartPage(actor.clientId(), actor.accountId(), "HOME".equals(page) ? "HOME" : "QUEUE");
    }
}
