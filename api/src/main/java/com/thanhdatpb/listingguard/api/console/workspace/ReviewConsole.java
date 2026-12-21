package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewEnabled;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Comment;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Round;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Rows;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.UnitCounts;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewStore;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.stereotype.Component;

/**
 * What the pages of the workspace show of the review (ADR-072): the statuses a person may filter by, what the page of a set and the page of a listing say about where
 * the review stands, the comments and the marks on the cells they are about, and how many rows of the sets of a list wait. Nothing is written here; every word a
 * person wrote is printed by the templates with {@code th:text}.
 */
@Component
@ReviewEnabled
public class ReviewConsole {

    /**
     * The mark of a cell that somebody wrote about, or the way to write about it. {@code open} is the number of comments not dealt with; {@code href} is where the mark
     * leads; {@code anchor} the id the mark has, so "go to the cell" finds it.
     */
    public record CellNote(String anchor, int open, String href, String text, String aria, String row, String column) {
    }

    /** A comment and its answers, worded for the page. {@code goHref} leads to the cell or the row it is about (null: the whole set). */
    public record CommentView(UUID id, String place, String author, String at, String iso, String body, boolean resolved, String resolvedBy, String goHref,
                              boolean mayResolve, boolean mayReply, List<CommentView> replies) {
    }

    /** Where the review of one unit stands, for the page of a set or of a listing; null when the listing's project asks for no review. */
    public record Panel(UUID rootId, String statusCode, boolean waiting, boolean sentBack, int rowsNew, int rowsChanged, boolean changesPending, boolean canSend,
                        boolean resend, boolean canTakeBack, boolean canOpenGate, String reviewHref, String sentBy, String sentAt, List<CommentView> comments,
                        int open, Map<String, CellNote> notes, boolean mayComment, boolean maySend) {

        public int unapproved() {
            return rowsNew + rowsChanged;
        }

        public CellNote note(UUID row, String column) {
            return notes.get(row + "|" + column);
        }
    }

    private final WorkspaceAccess access;
    private final ReviewStore store;
    private final ReviewTransitions transitions;
    private final ReviewService service;
    private final ConsoleMessages messages;

    ReviewConsole(WorkspaceAccess access, ReviewStore store, ReviewTransitions transitions, ReviewService service, ConsoleMessages messages) {
        this.access = access;
        this.store = store;
        this.transitions = transitions;
        this.service = service;
        this.messages = messages;
    }

    /** Whether any project the person sees asks for a review: only then do the lists offer its statuses and the menu its pages. */
    public boolean anyRequired(Actor actor) {
        var rules = access.projects();
        return rules.visibleProjects(actor).stream().anyMatch(p -> ReviewTransitions.requiredBy(rules.storedSettings(actor, p.id())));
    }

    /** Whether every one of these accounts is in a project that asks for a review: then a list of them marks nothing "ready to export". From the grants, no statement. */
    public boolean allRequired(Actor actor, java.util.Collection<com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount> accounts) {
        var rules = access.projects();
        return !accounts.isEmpty() && accounts.stream()
                .allMatch(a -> a.projectId() != null && ReviewTransitions.requiredBy(rules.storedSettings(actor, a.projectId())));
    }

    /** The statuses a filter offers. */
    public List<ListingStatus> statusChoices(Actor actor) {
        return anyRequired(actor) ? Arrays.asList(ListingStatus.values()) : ListingStatus.classic();
    }

    /** The projects among {@code within} that ask for a review and that the person reviews in. */
    public Set<UUID> reviewable(Actor actor, Set<UUID> within) {
        var rules = access.projects();
        Set<UUID> found = new java.util.LinkedHashSet<>();
        for (Project project : rules.visibleProjects(actor)) {
            if ((within == null || within.contains(project.id())) && ReviewTransitions.requiredBy(rules.storedSettings(actor, project.id()))
                    && (rules.can(actor, Operation.REVIEW, project.id(), null)
                            || rules.can(actor, Operation.INVESTIGATE_TRADEMARK, project.id(), null))) {
                found.add(project.id());
            }
        }
        return found;
    }

    /** The status of a set in words for the lists: whether its status says it is approved while rows of it wait. */
    public static boolean changesPending(ListingStatus status, int unapproved) {
        return unapproved > 0 && (status == ListingStatus.APPROVED || status == ListingStatus.EXPORTED || status == ListingStatus.LIVE);
    }

    /** How many rows of each of these sets are approved and how many wait, for the lists; sets of projects without a review are absent. One statement. */
    public Map<String, UnitCounts> counts(Actor actor, List<UUID> accountIds, List<String> keys) {
        List<UUID> accounts = new ArrayList<>();
        List<String> wanted = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            if (transitions.required(actor, accountIds.get(i))) {
                accounts.add(accountIds.get(i));
                wanted.add(keys.get(i));
            }
        }
        return store.counts(actor.clientId(), accounts, wanted);
    }

    public boolean required(Actor actor, UUID accountId) {
        return transitions.required(actor, accountId);
    }

    /** The one statement a page reads of the rows of its unit: the marks of ADR-070, what was approved, and whether anybody wrote anything about it. */
    public ReviewStore.PageRows read(Actor actor, List<Listing> members) {
        return store.pageRows(actor.clientId(), members.stream().map(Listing::id).toList());
    }

    /**
     * Where the review of a unit stands.
     *
     * @param read    what {@link #read} answered for the members of the unit
     * @param headers the header of a column of a row, as the page calls it
     * @param place   where the page shows a cell: the id to go to for a row and a column ({@code null} column: the row), or null when the page does not show it
     */
    public Panel panel(Actor actor, Unit unit, ReviewStore.PageRows read, Map<UUID, String> emails, BiFunction<Listing, String, String> headers,
                       BiFunction<UUID, String, String> place) {
        Rows rows = Rows.of(unit.members(), read.states());
        ListingStatus status = unit.orphan() ? null : unit.root().status();
        boolean waiting = status == ListingStatus.IN_REVIEW;
        boolean maySend = service.maySend(actor, unit);
        boolean mayReview = service.mayReview(actor, unit.accountId());
        Round round = waiting ? store.pending(actor.clientId(), unit.rootId()).orElse(null) : null;
        List<Comment> all = read.commented().contains(unit.rootId()) ? store.comments(actor.clientId(), unit.rootId()) : List.of();
        Map<String, CellNote> notes = new LinkedHashMap<>();
        List<CommentView> views = threads(actor, unit, all, emails, headers, place, mayReview || maySend, notes);
        int open = (int) all.stream().filter(Comment::open).count();
        boolean everApproved = !rows.approved().isEmpty() || !rows.changed().isEmpty();
        return new Panel(unit.rootId(), status == null ? "none" : status.name().toLowerCase(Locale.ROOT), waiting, status == ListingStatus.CHANGES_REQUESTED,
                rows.fresh().size(), rows.changed().size(), changesPending(status, rows.unapproved().size()),
                maySend && !waiting && !rows.unapproved().isEmpty(), everApproved, waiting && maySend,
                !unit.orphan() && access.canOpenGate(actor, unit.accountId()), waiting && mayReview ? "/console/workspace/review/" + unit.rootId() : null,
                round == null || round.submittedBy() == null ? null : emails.get(round.submittedBy()),
                round == null ? null : ConsoleDates.dateTime(messages, round.submittedAt()), views, open, notes, mayReview, maySend);
    }

    /** The comments of a unit as threads, oldest first, the open ones before the ones dealt with; fills the marks of the cells that have open ones. */
    public List<CommentView> threads(Actor actor, Unit unit, List<Comment> all, Map<UUID, String> emails, BiFunction<Listing, String, String> headers,
                              BiFunction<UUID, String, String> place, boolean mayAct, Map<String, CellNote> notes) {
        Map<UUID, List<Comment>> replies = new LinkedHashMap<>();
        all.stream().filter(c -> c.replyTo() != null).forEach(c -> replies.computeIfAbsent(c.replyTo(), k -> new ArrayList<>()).add(c));
        List<CommentView> views = new ArrayList<>();
        Map<String, int[]> openByCell = new LinkedHashMap<>();
        for (Comment comment : all) {
            if (comment.replyTo() != null) {
                continue;
            }
            Listing row = comment.listingId() == null ? null : unit.member(comment.listingId());
            String where = row == null ? messages.get(comment.listingId() == null ? "lrv.comment.place.set" : "lrv.comment.place.gone")
                    : comment.columnKey() == null ? row.sku() : row.sku() + " · " + headers.apply(row, comment.columnKey());
            String target = row == null ? null : place.apply(row.id(), comment.columnKey());
            if (comment.open() && row != null && comment.columnKey() != null) {
                openByCell.computeIfAbsent(row.id() + "|" + comment.columnKey(), k -> new int[1])[0]++;
            }
            List<CommentView> answers = replies.getOrDefault(comment.id(), List.of()).stream().map(a -> new CommentView(a.id(), where, who(emails, a.authorId()),
                    ConsoleDates.dateTime(messages, a.createdAt()), a.createdAt().toString(), a.body(), false, null, null, false, false, List.of())).toList();
            views.add(new CommentView(comment.id(), where, who(emails, comment.authorId()), ConsoleDates.dateTime(messages, comment.createdAt()),
                    comment.createdAt().toString(), comment.body(), comment.resolvedAt() != null,
                    comment.resolvedBy() == null ? null : who(emails, comment.resolvedBy()), target == null ? null : "#" + target, mayAct, mayAct, answers));
        }
        openByCell.forEach((key, count) -> {
            int bar = key.indexOf('|');
            UUID rowId = UUID.fromString(key.substring(0, bar));
            String column = key.substring(bar + 1);
            Listing row = unit.member(rowId);
            String first = views.stream().filter(v -> !v.resolved()).filter(v -> v.goHref() != null && v.goHref().equals("#" + place.apply(rowId, column)))
                    .findFirst().map(v -> "#comment-" + v.id()).orElse("#review-comments");
            notes.put(key, new CellNote(place.apply(rowId, column), count[0], first, String.valueOf(count[0]),
                    messages.get("lrv.cell.comments", count[0], row.sku(), headers.apply(row, column)), rowId.toString(), column));
        });
        views.sort(java.util.Comparator.comparing(CommentView::resolved));
        return views;
    }

    private String who(Map<UUID, String> emails, UUID person) {
        return person == null ? messages.get("lrv.person.gone") : emails.getOrDefault(person, messages.get("lrv.person.gone"));
    }

    /** The id a page gives the mark of a cell: the row and the column (a column key may hold anything, so it is told by its hash). */
    public static String anchor(UUID row, String column) {
        return column == null ? "row-" + row : "cn-" + row + "-" + Integer.toHexString(column.hashCode());
    }
}
