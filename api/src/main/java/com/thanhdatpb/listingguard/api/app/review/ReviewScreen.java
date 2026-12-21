package com.thanhdatpb.listingguard.api.app.review;

import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.ReviewConsole;
import com.thanhdatpb.listingguard.api.console.workspace.ReviewPageViews;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewEnabled;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewStore;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * The review as view models (ADR-072): the queue of the sets that wait, the page of one of them, the actions of a reviewer, and what a person
 * was told. The rules and the writes are {@link ReviewService}; this class holds what was in the Console's review controller. An empty answer
 * means the set is not there for this person.
 */
@Service
@ReviewEnabled
public class ReviewScreen {

    static final int PAGE_SIZE = 50;
    /** How much text of the grid one answer carries; the rest is asked for from {@code next} (a JSON answer stays under 150 KB). */
    private static final int GRID_BYTES = 90_000;
    private static final int NOTICES = 100;

    private final WorkspaceAccess access;
    private final ReviewService service;
    private final ReviewStore store;
    private final ReviewTransitions transitions;
    private final ReviewConsole console;
    private final ReviewPageViews pages;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final Clock clock;
    private final Environment environment;

    ReviewScreen(WorkspaceAccess access, ReviewService service, ReviewStore store, ReviewTransitions transitions, ReviewConsole console,
                 ReviewPageViews pages, ConsoleAccountRoles roles, ConsoleMessages messages, Clock clock, Environment environment) {
        this.access = access;
        this.service = service;
        this.store = store;
        this.transitions = transitions;
        this.console = console;
        this.pages = pages;
        this.roles = roles;
        this.messages = messages;
        this.clock = clock;
        this.environment = environment;
    }

    // ------------------------------------------------------------------ the queue

    /** The sets that wait, the oldest first. Empty for a person who reviews nothing anywhere. {@code page} counts from 1. */
    public Optional<ReviewViews.Queue> queue(Actor actor, String project, UUID account, UUID brand, UUID seller, int page) {
        ProjectAccess.Scope scope = access.scope(actor, project).orElse(null);
        if (scope == null || console.reviewable(actor, null).isEmpty()) {
            return Optional.empty();
        }
        java.util.Set<UUID> projects = console.reviewable(actor, scope.effective());
        var found = store.queue(actor.clientId(), projects, account, brand, seller, Math.max(0, page - 1), PAGE_SIZE);
        List<SellerAccount> accounts = access.accounts(actor).stream().filter(a -> projects.contains(a.projectId())).toList();
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<ReviewViews.Line> lines = new ArrayList<>();
        for (ReviewModels.QueueRow row : found.items()) {
            boolean own = actor.accountId().equals(row.ownerId()) || actor.accountId().equals(row.submittedBy());
            boolean mine = own && !"true".equals(access.projects().storedSettings(actor, row.projectId()).get("review.self-approve"));
            boolean mayApprove = access.projects().can(actor, Operation.REVIEW, row.projectId(), null);
            String why = !mayApprove ? messages.get("lrv.queue.why.investigation") : row.dirty() ? messages.get("lrv.queue.why.dirty") : mine ? messages.get("lrv.queue.why.own") : null;
            lines.add(new ReviewViews.Line(row.rootId(), row.roundId(), row.fingerprint(), row.sku(), row.title(), row.accountName(),
                    messages.get("workspace.marketplace." + lower(row.marketplace())), row.brand(), row.children(), row.rowsNew(),
                    row.rowsChanged(), row.errors(), row.warnings(), row.openComments(),
                    age(Duration.between(row.submittedAt(), clock.instant())), ConsoleDates.dateTime(messages, row.submittedAt()),
                    row.submittedBy() == null ? "" : emails.getOrDefault(row.submittedBy(), ""), why));
        }
        var brands = accounts.stream().filter(a -> a.brandId() != null)
                .collect(Collectors.toMap(SellerAccount::brandId, SellerAccount::brand, (a, b) -> a, LinkedHashMap::new))
                .entrySet().stream().map(e -> option(e.getKey(), e.getValue())).toList();
        var sellers = store.submitters(actor.clientId(), projects).stream()
                .map(id -> option(id, emails.getOrDefault(id, id.toString()))).toList();
        return Optional.of(new ReviewViews.Queue(accounts.stream().map(a -> option(a.id(), a.name())).toList(), brands, sellers,
                text(account), text(brand), text(seller), lines, found.page() + 1, found.pages(), found.total()));
    }

    private String age(Duration waited) {
        long minutes = Math.max(0, waited.toMinutes());
        return minutes < 60 ? messages.get("lrv.age.minutes", minutes) : minutes < 48 * 60 ? messages.get("lrv.age.hours", minutes / 60)
                : messages.get("lrv.age.days", minutes / (24 * 60));
    }

    /** Approves several clean sets at once; what changed meanwhile, or is not clean, is left and said. */
    public ReviewViews.Said approveClean(Actor actor, ReviewViews.Bulk bulk) {
        var items = bulk.items() == null ? List.<ReviewViews.BulkItem>of() : bulk.items();
        if (items.isEmpty()) {
            return new ReviewViews.Said(null, messages.get("lrv.bulk.none"));
        }
        var outcomes = service.approveClean(actor, items.stream()
                .map(i -> new ReviewService.BulkItem(i.root(), i.round(), i.fingerprint())).toList());
        var done = outcomes.stream().filter(o -> o.result() == ReviewService.BulkResult.APPROVED).toList();
        String left = outcomes.stream().filter(o -> o.result() != ReviewService.BulkResult.APPROVED)
                .map(o -> o.sku() + " (" + messages.get("lrv.bulk.result." + lower(o.result())) + ")").collect(Collectors.joining(", "));
        return new ReviewViews.Said(messages.get("lrv.bulk.done", done.size(), done.stream().mapToInt(ReviewService.BulkOutcome::rows).sum()),
                left.isEmpty() ? null : messages.get("lrv.bulk.left", left));
    }

    // ------------------------------------------------------------------ the page of a set

    /**
     * The page of the set of this listing: any row of a set names it, and the answer's {@code id} is the row that names the review.
     * {@code from} is the first row of the grid to carry.
     */
    public Optional<ReviewViews.Set> set(Actor actor, UUID id, UUID row, boolean allColumns, int from) {
        Listing listing = access.listing(actor, id).orElse(null);
        if (listing == null || !service.mayInvestigate(actor, listing.accountId()) || !console.required(actor, listing.accountId())) {
            return Optional.empty();
        }
        ReviewModels.Unit unit = transitions.unitOf(listing).orElse(null);
        if (unit == null) {
            return Optional.empty();
        }
        SellerAccount account = access.account(actor, unit.accountId()).orElse(null);
        if (account == null) {
            return Optional.empty();
        }
        ReviewStore.PageRows read = console.read(actor, unit.members());
        ReviewModels.Round round = store.pending(actor.clientId(), unit.rootId()).orElse(null);
        List<ReviewModels.Comment> all = read.commented().contains(unit.rootId()) ? store.comments(actor.clientId(), unit.rootId()) : List.of();
        Map<UUID, Integer> openByRow = new LinkedHashMap<>();
        all.stream().filter(c -> c.open() && c.listingId() != null).forEach(c -> openByRow.merge(c.listingId(), 1, Integer::sum));
        UUID focus = row != null ? row : unit.rootId().equals(id) ? null : id;
        ReviewPageViews.Plain page = pages.plain(actor, unit, account, read.states(), allColumns, focus, openByRow);
        List<ReviewPageViews.PlainRow> inGrid = page.rows().stream().filter(ReviewPageViews.PlainRow::inGrid).toList();
        Map<UUID, String> emails = roles.emails(actor.clientId());

        java.util.Set<UUID> shown = inGrid.stream().map(ReviewPageViews.PlainRow::id).collect(Collectors.toSet());
        java.util.Set<String> columns = page.columns().stream().map(ReviewPageViews.Column::key).collect(Collectors.toSet());
        boolean mayApprove = service.mayReview(actor, unit.accountId());
        var threads = console.threads(actor, unit, all, emails, (member, column) -> page.headerOf().getOrDefault(column, column),
                (member, column) -> !shown.contains(member) ? null
                        : column != null && columns.contains(column) ? member + "|" + column : member.toString(), true, new LinkedHashMap<>());
        var comments = threads.stream().map(c -> {
            String target = c.goHref() == null ? null : c.goHref().substring(1);
            int bar = target == null ? -1 : target.indexOf('|');
            return new ReviewViews.Comment(c.id(), c.place(), c.author(), c.at(), c.body(), c.resolved(), c.resolvedBy(),
                    target == null ? null : UUID.fromString(bar < 0 ? target : target.substring(0, bar)),
                    bar < 0 ? null : target.substring(bar + 1), mayApprove && c.mayResolve(),
                    c.replies().stream().map(r -> new ReviewViews.Reply(r.id(), r.author(), r.at(), r.body())).toList());
        }).toList();

        List<ReviewViews.GridRow> grid = new ArrayList<>();
        int bytes = 0;
        int index = Math.max(0, from);
        while (index < inGrid.size() && (grid.isEmpty() || bytes + size(inGrid.get(index)) <= GRID_BYTES)) {
            ReviewPageViews.PlainRow r = inGrid.get(index++);
            bytes += size(r);
            grid.add(new ReviewViews.GridRow(r.id(), r.sku(), r.parent(), r.group(), r.groupLabel(), r.basis(), r.hash(),
                    r.cells().stream().map(c -> new ReviewViews.Cell(c.value(), c.before(), c.mark(), c.markLabel())).toList(),
                    r.findings().stream()
                            .map(f -> new ReviewViews.Finding(f.severity(), f.level(), f.message(), f.column(), f.evidence())).toList()));
        }

        Listing head = unit.root() != null ? unit.root() : unit.members().get(0);
        long newComments = round == null ? 0 : all.stream().filter(c -> c.open() && round.id().equals(c.reviewId())).count();
        boolean own = service.own(actor, unit, round) && !service.selfApproveAllowed(actor, unit.accountId());
        UUID next = store.next(actor.clientId(), console.reviewable(actor, null), unit.rootId(), round).orElse(null);
        return Optional.of(new ReviewViews.Set(unit.rootId(), account.projectId(), head.sku(), head.title(), account.name(),
                messages.get("workspace.marketplace." + lower(account.marketplace())), account.brand(), lower(head.status()),
                messages.get("workspace.status." + lower(head.status())), round == null ? null : round.id(),
                round == null || round.submittedBy() == null ? "" : emails.getOrDefault(round.submittedBy(), ""),
                round == null ? "" : ConsoleDates.dateTime(messages, round.submittedAt()), own, access.canOpenGate(actor, unit.accountId()) && !page.mandatoryBlock(),
                page.blockedRows(), page.unapproved(), page.fresh(), page.changed(), newComments, allColumns,
                page.columns().stream().map(c -> new ReviewViews.Column(c.key(), c.header(), c.longText())).toList(),
                page.rows().stream().map(r -> new ReviewViews.RowLine(r.id(), r.sku(), r.parent(), r.group(), r.groupLabel(), r.errors(),
                        r.warnings(), r.openComments())).toList(),
                grid, index < inGrid.size() ? index : null, comments,
                mayApprove ? store.templates(actor.clientId(), account.projectId()).stream().map(t -> option(t.id(), t.body())).toList() : List.of(),
                access.projects().can(actor, Operation.MANAGE_REVIEW, account.projectId(), null), next,
                AppWebRoutes.LISTINGS.path() + "/" + unit.rootId()));
    }

    private static int size(ReviewPageViews.PlainRow row) {
        int bytes = 200;
        for (ReviewPageViews.PlainCell cell : row.cells()) {
            bytes += 60 + utf8(cell.value()) + utf8(cell.before());
        }
        for (ReviewPageViews.PlainFinding finding : row.findings()) {
            bytes += 120 + utf8(finding.message()) + utf8(finding.evidence());
        }
        return bytes;
    }

    private static int utf8(String text) {
        return text == null ? 0 : text.getBytes(StandardCharsets.UTF_8).length;
    }

    // ------------------------------------------------------------------ the decisions

    public ReviewViews.Decision approve(Actor actor, UUID id, ReviewViews.Approval choice) {
        UUID next = nextAfter(actor, id);
        var approval = service.approve(actor, id, choice.round(), choice.seen() == null ? Map.of() : choice.seen(),
                Boolean.TRUE.equals(choice.open()), choice.reason());
        if (!approval.done()) {
            var blockers = approval.blockers().stream().map(b -> b.sku() + ": " + b.verdict().blocks().stream()
                    .map(block -> messages.get("workspace.block." + lower(block))).collect(Collectors.joining(", "))).toList();
            return new ReviewViews.Decision(false, null, blockers, null);
        }
        return new ReviewViews.Decision(true, messages.get("lrv.approved", approval.rows()), List.of(), next);
    }

    public ReviewViews.Decision sendBack(Actor actor, UUID id, ReviewViews.SendBack choice) {
        UUID next = nextAfter(actor, id);
        int comments = service.requestChanges(actor, id, choice.round(), choice.note());
        return new ReviewViews.Decision(true, messages.get("lrv.sentback", comments), List.of(), next);
    }

    private UUID nextAfter(Actor actor, UUID id) {
        var round = store.pending(actor.clientId(), id).orElse(null);
        return store.next(actor.clientId(), console.reviewable(actor, null), id, round).orElse(null);
    }

    // ------------------------------------------------------------------ comments and sentences

    public ReviewViews.Said comment(Actor actor, UUID id, ReviewViews.NewComment comment) {
        service.comment(actor, id, comment.listing(), comment.column(), comment.body() == null ? "" : comment.body(), comment.replyTo());
        return new ReviewViews.Said(messages.get(comment.replyTo() == null ? "lrv.comment.saved" : "lrv.reply.saved"), null);
    }

    public ReviewViews.Said resolve(Actor actor, UUID id, UUID comment, boolean resolved) {
        service.resolve(actor, id, comment, resolved);
        return new ReviewViews.Said(messages.get(resolved ? "lrv.comment.resolved" : "lrv.comment.reopened"), null);
    }

    /** The sentences belong to the project of the set; empty when the person does not see it. */
    public Optional<ReviewViews.Said> sentence(Actor actor, UUID id, ReviewViews.Sentence sentence) {
        SellerAccount account = access.listing(actor, id).flatMap(l -> access.account(actor, l.accountId())).orElse(null);
        if (account == null) {
            return Optional.empty();
        }
        if (sentence.id() == null) {
            service.addSentence(actor, account.projectId(), sentence.body());
        } else if (Boolean.TRUE.equals(sentence.delete())) {
            service.removeSentence(actor, sentence.id());
            return Optional.of(new ReviewViews.Said(messages.get("lrv.sentence.removed"), null));
        } else {
            service.changeSentence(actor, sentence.id(), sentence.body());
        }
        return Optional.of(new ReviewViews.Said(messages.get("lrv.sentence.saved"), null));
    }

    // ------------------------------------------------------------------ the review of a listing, for who sends it

    /** The review of the set of this listing as its sender sees it; empty when the listing is not seen or its project asks for no review. */
    public Optional<ReviewViews.Panel> panel(Actor actor, UUID id) {
        Listing listing = access.listing(actor, id).orElse(null);
        if (listing == null || !console.required(actor, listing.accountId())) {
            return Optional.empty();
        }
        ReviewModels.Unit unit = transitions.unitOf(listing).orElse(null);
        if (unit == null) {
            return Optional.empty();
        }
        ReviewConsole.Panel panel = console.panel(actor, unit, console.read(actor, unit.members()), roles.emails(actor.clientId()), (member, column) -> column,
                (member, column) -> null);
        List<ReviewViews.Comment> comments = panel.comments().stream().map(c -> new ReviewViews.Comment(c.id(), c.place(), c.author(), c.at(), c.body(),
                c.resolved(), c.resolvedBy(), null, null, c.mayResolve(),
                c.replies().stream().map(r -> new ReviewViews.Reply(r.id(), r.author(), r.at(), r.body())).toList())).toList();
        return Optional.of(new ReviewViews.Panel(unit.rootId(), panel.statusCode(), panel.waiting(), panel.sentBack(), panel.rowsNew(), panel.rowsChanged(),
                panel.canSend(), panel.resend(), panel.canTakeBack(), panel.reviewHref(), panel.sentBy(), panel.sentAt(), comments, panel.open(), panel.mayComment()));
    }

    /** Takes the set back to a draft, by who may send it. */
    public ReviewViews.Said withdraw(Actor actor, UUID id) {
        return new ReviewViews.Said(messages.get("lrv.withdrawn", service.withdraw(actor, id)), null);
    }

    /** Sends the set again for review; what holds it back is the {@code problem}, nothing was written then. */
    public ReviewViews.Said resend(Actor actor, UUID id) {
        List<ReviewService.SubmitOutcome> outcomes = service.send(actor, List.of(id), false, null);
        if (outcomes.size() == 1 && outcomes.get(0).result() == ReviewService.SubmitResult.UNKNOWN) {
            return new ReviewViews.Said(null, messages.get("lrv.send.result.unknown"));
        }
        List<ReviewService.SubmitOutcome> sent = outcomes.stream().filter(ReviewService.SubmitOutcome::sent).toList();
        if (!sent.isEmpty()) {
            return new ReviewViews.Said(messages.get("lrv.send.done", sent.size(), sent.stream().mapToInt(ReviewService.SubmitOutcome::rows).sum()), null);
        }
        String left = outcomes.stream().map(o -> o.result() == ReviewService.SubmitResult.BLOCKED
                ? o.sku() + ": " + o.blockers().stream().map(b -> b.sku() + " (" + b.verdict().blocks().stream()
                        .map(block -> messages.get("workspace.block." + lower(block))).collect(Collectors.joining(", ")) + ")").collect(Collectors.joining("; "))
                : o.sku() + ": " + messages.get("lrv.send.result." + o.result().name().toLowerCase(Locale.ROOT))).collect(Collectors.joining(" | "));
        return new ReviewViews.Said(null, messages.get("lrv.send.left", outcomes.size(), left));
    }

    // ------------------------------------------------------------------ what a person was told

    /** Empty where no project the person sees asks for a review. */
    public Optional<ReviewViews.Notices> notices(Actor actor) {
        if (!console.anyRequired(actor)) {
            return Optional.empty();
        }
        var projects = access.projects().visibleProjects(actor).stream().map(p -> p.id()).collect(Collectors.toSet());
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<ReviewViews.Notice> items = store.notices(actor.clientId(), actor.accountId(), projects, NOTICES).stream().map(n -> {
            String who = n.actorId() == null ? messages.get("lrv.person.gone")
                    : emails.getOrDefault(n.actorId(), messages.get("lrv.person.gone"));
            return new ReviewViews.Notice(n.id(), messages.get("lrv.notice." + lower(n.kind()), who, n.rows(), n.comments()), n.sku(),
                    n.accountName(), AppWebRoutes.LISTINGS.path() + "/" + n.rootListingId(), ConsoleDates.dateTime(messages, n.createdAt()),
                    n.readAt() == null);
        }).toList();
        var preference = store.preference(actor.clientId(), actor.accountId());
        return Optional.of(new ReviewViews.Notices(items, items.stream().filter(ReviewViews.Notice::unread).count(), preference.email(),
                preference.dailyDigest(), !console.reviewable(actor, null).isEmpty()));
    }

    public ReviewViews.Said markRead(Actor actor) {
        return new ReviewViews.Said(messages.get("lrv.notices.read", store.markRead(actor.clientId(), actor.accountId())), null);
    }

    public ReviewViews.Said prefer(Actor actor, ReviewViews.Preference preference) {
        store.putPreference(actor.clientId(), actor.accountId(), new ReviewModels.Preference(preference.email(), preference.digest()));
        return new ReviewViews.Said(messages.get("lrv.prefs.saved"), null);
    }

    /** The words of a refusal of the review. */
    public String refusal(String code) {
        return messages.get("workspace.error." + code);
    }

    private static ReviewViews.Option option(UUID id, String label) {
        return new ReviewViews.Option(id.toString(), label);
    }

    private static String text(UUID id) {
        return id == null ? "" : id.toString();
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
