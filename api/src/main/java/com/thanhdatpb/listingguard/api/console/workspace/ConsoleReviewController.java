package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.project.ProjectViews;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Page;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewEnabled;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Comment;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Preference;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.QueueRow;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Round;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.SubmitOutcome;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewStore;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The pages of the review (ADR-072 §6): the queue of the sets that wait, the page of one of them, the actions of a reviewer and of a seller (send, approve, send
 * back, take back, comment, keep sentences), and what a person was told with what they chose about e-mails. A set of a project the person does not see is a 404;
 * the pages of a reviewer are a 404 to who reviews nothing there; a change a person may not make is refused. Every page is {@code no-store}; every value a person
 * wrote is printed with {@code th:text}.
 */
@Controller
@RequestMapping("/console/workspace")
@ReviewEnabled
public class ConsoleReviewController {

    static final int PAGE_SIZE = 50;

    record QueueLine(UUID rootId, String sku, String title, String account, String marketplace, String brand, int children, int fresh, int changed, int errors,
                     int warnings, int comments, String age, String sentAt, String sentBy, boolean selectable, String item, String why) {
    }

    record Choice(String value, String label) {
    }

    record NoticeLine(long id, String text, String sku, String account, String href, String at, String iso, boolean unread, String kind) {
    }

    private final WorkspaceAccess access;
    private final ReviewService service;
    private final ReviewStore store;
    private final ReviewTransitions transitions;
    private final ReviewConsole console;
    private final ReviewPageViews pages;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final Clock clock;

    public ConsoleReviewController(WorkspaceAccess access, ReviewService service, ReviewStore store, ReviewTransitions transitions, ReviewConsole console,
                                   ReviewPageViews pages, ConsoleAccountRoles roles, ConsoleMessages messages, Clock clock) {
        this.access = access;
        this.service = service;
        this.store = store;
        this.transitions = transitions;
        this.console = console;
        this.pages = pages;
        this.roles = roles;
        this.messages = messages;
        this.clock = clock;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    /** What a refusal of the review is over HTTP: what is not there is a 404, what is not allowed a 403, and anything else a sentence on the page the person came from. */
    private String refused(WorkspaceException e, RedirectAttributes redirect, String to) {
        if (e.code().endsWith(".unknown")) {
            throw notFound();
        }
        if ("forbidden".equals(e.code())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        redirect.addFlashAttribute("error", messages.get("workspace.error." + e.code()));
        return "redirect:" + to;
    }

    // ------------------------------------------------------------------ the queue

    /** The number of sets that wait in the projects this person reviews, as plain text; the menu asks for it after the page (ADR-075). */
    @GetMapping(path = "/review/badge", produces = org.springframework.http.MediaType.TEXT_PLAIN_VALUE)
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<String> badge(@AuthenticationPrincipal ConsoleUser user) {
        Actor actor = actor(user);
        Set<UUID> projects = console.reviewable(actor, null);
        long waiting = projects.isEmpty() ? 0 : store.queue(actor.clientId(), projects, null, null, null, 0, 1).total();
        return org.springframework.http.ResponseEntity.ok().header(org.springframework.http.HttpHeaders.CACHE_CONTROL, "private, max-age=60")
                .body(String.valueOf(waiting));
    }

    @GetMapping("/review")
    public String queue(@AuthenticationPrincipal ConsoleUser user, @RequestParam Map<String, String> params, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        ProjectAccess.Scope scope = access.scope(actor, params.get("project")).orElseThrow(ConsoleReviewController::notFound);
        Set<UUID> everywhere = console.reviewable(actor, null);
        if (everywhere.isEmpty()) {
            throw notFound();
        }
        Set<UUID> projects = console.reviewable(actor, scope.effective());
        int number = 0;
        try {
            number = Math.max(0, Integer.parseInt(params.getOrDefault("page", "0")));
        } catch (NumberFormatException ignored) {
            // an unreadable page number is the first page
        }
        UUID account = uuid(params.get("account"));
        UUID brand = uuid(params.get("brand"));
        UUID seller = uuid(params.get("seller"));
        Page<QueueRow> found = store.queue(actor.clientId(), projects, account, brand, seller, number, PAGE_SIZE);
        List<SellerAccount> accounts = access.accounts(actor).stream().filter(a -> projects.contains(a.projectId())).toList();
        Map<UUID, String> emails = roles.emails(actor.clientId());
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        List<QueueLine> lines = new ArrayList<>();
        for (QueueRow row : found.items()) {
            boolean own = actor.accountId().equals(row.ownerId()) || actor.accountId().equals(row.submittedBy());
            boolean mine = own && !"true".equals(access.projects().storedSettings(actor, row.projectId()).get("review.self-approve"));
            String why = row.dirty() ? messages.get("lrv.queue.why.dirty") : mine ? messages.get("lrv.queue.why.own") : null;
            lines.add(new QueueLine(row.rootId(), row.sku(), row.title(), row.accountName(), labels.marketplace(row.marketplace()), row.brand(), row.children(),
                    row.rowsNew(), row.rowsChanged(), row.errors(), row.warnings(), row.openComments(), age(Duration.between(row.submittedAt(), clock.instant())),
                    ConsoleDates.dateTime(messages, row.submittedAt()), row.submittedBy() == null ? "" : emails.getOrDefault(row.submittedBy(), ""), why == null,
                    row.rootId() + ":" + row.roundId() + ":" + row.fingerprint(), why));
        }
        ProjectViews.fill(model, scope, "/console/workspace/review", messages);
        model.addAttribute("lines", lines);
        model.addAttribute("total", found.total());
        model.addAttribute("pageNumber", found.page());
        model.addAttribute("pages", found.pages());
        model.addAttribute("accounts", accounts);
        model.addAttribute("brands", accounts.stream().filter(a -> a.brandId() != null).collect(Collectors.toMap(SellerAccount::brandId, SellerAccount::brand,
                (a, b) -> a, LinkedHashMap::new)));
        List<Choice> sellers = new ArrayList<>();
        store.submitters(actor.clientId(), projects).forEach(id -> sellers.add(new Choice(id.toString(), emails.getOrDefault(id, id.toString()))));
        model.addAttribute("sellers", sellers);
        model.addAttribute("filterAccount", account == null ? "" : account.toString());
        model.addAttribute("filterBrand", brand == null ? "" : brand.toString());
        model.addAttribute("filterSeller", seller == null ? "" : seller.toString());
        model.addAttribute("filtered", account != null || brand != null || seller != null);
        model.addAttribute("project", params.getOrDefault("project", ""));
        model.addAttribute("prevHref", href(params, found.page() - 1));
        model.addAttribute("nextHref", href(params, found.page() + 1));
        return "console/review-list";
    }

    private static String href(Map<String, String> params, int page) {
        var href = org.springframework.web.util.UriComponentsBuilder.fromPath("/console/workspace/review");
        for (String name : List.of("project", "account", "brand", "seller")) {
            String value = params.get(name);
            if (value != null && !value.isBlank()) {
                href.queryParam(name, value);
            }
        }
        if (page > 0) {
            href.queryParam("page", page);
        }
        return href.build().encode().toUriString();
    }

    private String age(Duration waited) {
        long minutes = Math.max(0, waited.toMinutes());
        return minutes < 60 ? messages.get("lrv.age.minutes", minutes) : minutes < 48 * 60 ? messages.get("lrv.age.hours", minutes / 60)
                : messages.get("lrv.age.days", minutes / (24 * 60));
    }

    @PostMapping("/review/approve-bulk")
    public String approveBulk(@AuthenticationPrincipal ConsoleUser user, @RequestParam MultiValueMap<String, String> params, RedirectAttributes redirect) {
        Actor actor = actor(user);
        List<ReviewService.BulkItem> items = new ArrayList<>();
        for (String text : params.getOrDefault("item", List.of())) {
            String[] parts = text.split(":");
            if (parts.length != 3 || uuid(parts[0]) == null || uuid(parts[1]) == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            items.add(new ReviewService.BulkItem(uuid(parts[0]), uuid(parts[1]), parts[2]));
        }
        String back = "/console/workspace/review";
        if (items.isEmpty()) {
            redirect.addFlashAttribute("error", messages.get("lrv.bulk.none"));
            return "redirect:" + back;
        }
        try {
            List<ReviewService.BulkOutcome> outcomes = service.approveClean(actor, items);
            List<ReviewService.BulkOutcome> done = outcomes.stream().filter(o -> o.result() == ReviewService.BulkResult.APPROVED).toList();
            redirect.addFlashAttribute("notice", messages.get("lrv.bulk.done", done.size(), done.stream().mapToInt(ReviewService.BulkOutcome::rows).sum()));
            String left = outcomes.stream().filter(o -> o.result() != ReviewService.BulkResult.APPROVED)
                    .map(o -> o.sku() + " (" + messages.get("lrv.bulk.result." + o.result().name().toLowerCase(Locale.ROOT)) + ")").collect(Collectors.joining(", "));
            if (!left.isEmpty()) {
                redirect.addFlashAttribute("error", messages.get("lrv.bulk.left", left));
            }
            return "redirect:" + back;
        } catch (WorkspaceException e) {
            return refused(e, redirect, back);
        }
    }

    // ------------------------------------------------------------------ the page of a set that waits

    @GetMapping("/review/{id}")
    public String page(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                       HttpServletResponse response) {
        noStore(response);
        return fill(actor(user), id, params, model, null, null);
    }

    private String fill(Actor actor, UUID id, Map<String, String> params, Model model, String banner, List<ReviewModels.Blocker> blockers) {
        Listing listing = access.listing(actor, id).orElseThrow(ConsoleReviewController::notFound);
        if (!service.mayReview(actor, listing.accountId()) || !console.required(actor, listing.accountId())) {
            throw notFound();
        }
        Unit unit = transitions.unitOf(listing).orElseThrow(ConsoleReviewController::notFound);
        if (!unit.rootId().equals(id)) {
            return "redirect:/console/workspace/review/" + unit.rootId() + "?row=" + id;
        }
        SellerAccount account = access.account(actor, unit.accountId()).orElseThrow(ConsoleReviewController::notFound);
        ReviewStore.PageRows read = console.read(actor, unit.members());
        Round round = store.pending(actor.clientId(), unit.rootId()).orElse(null);
        List<Comment> all = read.commented().contains(unit.rootId()) ? store.comments(actor.clientId(), unit.rootId()) : List.of();
        Map<UUID, Integer> openByRow = new LinkedHashMap<>();
        Map<String, Integer> openByCell = new LinkedHashMap<>();
        all.stream().filter(c -> c.open() && c.listingId() != null).forEach(c -> {
            openByRow.merge(c.listingId(), 1, Integer::sum);
            if (c.columnKey() != null) {
                openByCell.merge(c.listingId() + "|" + c.columnKey(), 1, Integer::sum);
            }
        });
        Map<String, ReviewConsole.CellNote> counted = new LinkedHashMap<>();
        openByCell.forEach((key, n) -> {
            Listing row = unit.member(UUID.fromString(key.substring(0, 36)));
            if (row != null) {
                counted.put(key, new ReviewConsole.CellNote(null, n, null, String.valueOf(n), messages.get("lrv.cell.comments", n, row.sku(), key.substring(37)), null, null));
            }
        });
        String here = "/console/workspace/review/" + unit.rootId();
        boolean allColumns = "all".equals(params.get("cols"));
        UUID focus = uuid(params.get("row"));
        ReviewPageViews.Page page = pages.build(actor, unit, account, read.states(), allColumns, focus, openByRow, counted, here);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        Set<UUID> shownRows = page.grid().stream().map(ReviewPageViews.Row::id).collect(Collectors.toSet());
        Map<String, ReviewConsole.CellNote> unused = new LinkedHashMap<>();
        List<ReviewConsole.CommentView> comments = console.threads(actor, unit, all, emails, (row, column) -> page.headerOf().getOrDefault(column, column),
                (row, column) -> !shownRows.contains(row) ? null : column != null && page.columns().stream().anyMatch(c -> c.key().equals(column))
                        ? ReviewConsole.anchor(row, column) : "row-" + row, true, unused);
        long newComments = round == null ? 0 : all.stream().filter(c -> c.open() && round.id().equals(c.reviewId())).count();
        boolean own = service.own(actor, unit, round) && !service.selfApproveAllowed(actor, unit.accountId());
        var rules = access.projects();
        Set<UUID> projects = console.reviewable(actor, null);
        UUID next = store.next(actor.clientId(), projects, unit.rootId(), round).orElse(null);
        Listing head = unit.root() != null ? unit.root() : unit.members().get(0);
        model.addAttribute("rootId", unit.rootId());
        model.addAttribute("title", head.sku());
        model.addAttribute("headTitle", head.title());
        model.addAttribute("account", account);
        model.addAttribute("marketplaceLabel", new WorkspaceLabels(messages).marketplace(account.marketplace()));
        model.addAttribute("statusCode", head.status().name().toLowerCase(Locale.ROOT));
        model.addAttribute("statusLabel", new WorkspaceLabels(messages).status(head.status()));
        model.addAttribute("rv", page);
        model.addAttribute("round", round);
        model.addAttribute("sentBy", round == null || round.submittedBy() == null ? "" : emails.getOrDefault(round.submittedBy(), ""));
        model.addAttribute("sentAt", round == null ? "" : ConsoleDates.dateTime(messages, round.submittedAt()));
        model.addAttribute("own", own);
        model.addAttribute("canOpenGate", access.canOpenGate(actor, unit.accountId()));
        model.addAttribute("canManageSentences", rules.can(actor, Operation.MANAGE_REVIEW, account.projectId(), null));
        model.addAttribute("sentences", store.templates(actor.clientId(), account.projectId()));
        model.addAttribute("projectId", account.projectId());
        model.addAttribute("comments", comments);
        model.addAttribute("newComments", newComments);
        model.addAttribute("nextHref", next == null ? null : "/console/workspace/review/" + next);
        model.addAttribute("here", here);
        model.addAttribute("staleBanner", banner);
        model.addAttribute("blockers", blockers == null ? null : blockers.stream().map(b -> b.sku() + ": "
                + b.verdict().blocks().stream().map(new WorkspaceLabels(messages)::block).collect(Collectors.joining(", "))).toList());
        UUID chosenRow = uuid(params.get("row"));
        String chosenColumn = params.get("col");
        model.addAttribute("chosenRow", chosenRow != null && unit.member(chosenRow) != null ? chosenRow : null);
        model.addAttribute("chosenColumn", chosenColumn != null && page.headerOf().containsKey(chosenColumn) ? chosenColumn : null);
        model.addAttribute("chosenPlace", chosenRow == null || unit.member(chosenRow) == null ? messages.get("lrv.comment.place.set")
                : chosenColumn == null || !page.headerOf().containsKey(chosenColumn) ? unit.member(chosenRow).sku()
                : unit.member(chosenRow).sku() + " · " + page.headerOf().get(chosenColumn));
        model.addAttribute("trail", List.of(new String[] {messages.get("lrv.queue.title"), "/console/workspace/review"}, new String[] {head.sku(), null}));
        model.addAttribute("setHref", unit.family() ? "/console/workspace/families/" + unit.rootId() : "/console/workspace/listings/" + unit.rootId());
        return "console/review-set";
    }

    @PostMapping("/review/{id}/approve")
    public String approve(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam MultiValueMap<String, String> params, Model model,
                          RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Map<UUID, String> seen = new LinkedHashMap<>();
        for (String text : params.getOrDefault("seen", List.of())) {
            int colon = text.indexOf(':');
            UUID row = colon < 0 ? null : uuid(text.substring(0, colon));
            if (row == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            seen.put(row, text.substring(colon + 1));
        }
        try {
            UUID next = nextAfter(actor, id);
            ReviewService.Approval approval = service.approve(actor, id, uuid(params.getFirst("round")), seen, params.containsKey("open"), params.getFirst("reason"));
            if (!approval.done()) {
                response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
                return fill(actor, id, Map.of(), model, null, approval.blockers());
            }
            redirect.addFlashAttribute("notice", messages.get("lrv.approved", approval.rows()));
            return "redirect:" + (next == null ? "/console/workspace/review" : "/console/workspace/review/" + next);
        } catch (ReviewService.Stale stale) {
            response.setStatus(HttpStatus.CONFLICT.value());
            return fill(actor, id, Map.of(), model, messages.get("workspace.error.review.stale"), null);
        } catch (WorkspaceException e) {
            return refused(e, redirect, "/console/workspace/review/" + id);
        } catch (ListingEditor.VersionConflict e) {
            response.setStatus(HttpStatus.CONFLICT.value());
            return fill(actor, id, Map.of(), model, messages.get("workspace.error.review.stale"), null);
        }
    }

    private UUID nextAfter(Actor actor, UUID id) {
        Round round = store.pending(actor.clientId(), id).orElse(null);
        return store.next(actor.clientId(), console.reviewable(actor, null), id, round).orElse(null);
    }

    @PostMapping("/review/{id}/changes")
    public String changes(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                          RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        try {
            UUID next = nextAfter(actor, id);
            int comments = service.requestChanges(actor, id, uuid(params.get("round")), params.get("note"));
            redirect.addFlashAttribute("notice", messages.get("lrv.sentback", comments));
            return "redirect:" + (next == null ? "/console/workspace/review" : "/console/workspace/review/" + next);
        } catch (ReviewService.Stale stale) {
            response.setStatus(HttpStatus.CONFLICT.value());
            return fill(actor, id, Map.of(), model, messages.get("workspace.error.review.stale"), null);
        } catch (WorkspaceException e) {
            return refused(e, redirect, "/console/workspace/review/" + id);
        }
    }

    // ------------------------------------------------------------------ send and take back

    /** Where an action came from: a fixed set of pages, never an address a form carries. */
    private static String back(String from, UUID id) {
        if (id != null) {
            switch (from == null ? "" : from) {
                case "family":
                    return "/console/workspace/families/" + id;
                case "listing":
                    return "/console/workspace/listings/" + id;
                case "review":
                    return "/console/workspace/review/" + id;
                default:
            }
        }
        return "changes".equals(from) ? "/console/workspace/changes" : "/console/workspace";
    }

    @PostMapping("/review/send")
    public String send(@AuthenticationPrincipal ConsoleUser user, @RequestParam MultiValueMap<String, String> params, RedirectAttributes redirect) {
        Actor actor = actor(user);
        List<UUID> ids = new ArrayList<>();
        for (String name : List.of("listing", "member")) {
            params.getOrDefault(name, List.of()).forEach(text -> {
                if (uuid(text) != null) {
                    ids.add(uuid(text));
                }
            });
        }
        String to = back(params.getFirst("from"), uuid(params.getFirst("id")));
        if (ids.isEmpty()) {
            redirect.addFlashAttribute("error", messages.get("lrv.send.none"));
            return "redirect:" + to;
        }
        try {
            List<SubmitOutcome> outcomes = service.send(actor, ids, params.containsKey("open"), params.getFirst("reason"));
            if (outcomes.size() == 1 && outcomes.get(0).result() == ReviewService.SubmitResult.UNKNOWN) {
                throw notFound();
            }
            List<SubmitOutcome> sent = outcomes.stream().filter(SubmitOutcome::sent).toList();
            if (!sent.isEmpty()) {
                redirect.addFlashAttribute("notice", messages.get("lrv.send.done", sent.size(), sent.stream().mapToInt(SubmitOutcome::rows).sum()));
            }
            WorkspaceLabels labels = new WorkspaceLabels(messages);
            String left = outcomes.stream().filter(o -> !o.sent()).map(o -> o.result() == ReviewService.SubmitResult.BLOCKED
                    ? o.sku() + ": " + o.blockers().stream().map(b -> b.sku() + " (" + b.verdict().blocks().stream().map(labels::block).collect(Collectors.joining(", ")) + ")")
                            .collect(Collectors.joining("; "))
                    : o.sku() + ": " + messages.get("lrv.send.result." + o.result().name().toLowerCase(Locale.ROOT))).collect(Collectors.joining(" | "));
            if (!left.isEmpty()) {
                redirect.addFlashAttribute("error", messages.get("lrv.send.left", outcomes.size() - sent.size(), left));
            }
            return "redirect:" + to;
        } catch (WorkspaceException e) {
            return refused(e, redirect, to);
        }
    }

    @PostMapping("/review/{id}/withdraw")
    public String withdraw(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        Actor actor = actor(user);
        String to = back(params.get("from"), id);
        try {
            redirect.addFlashAttribute("notice", messages.get("lrv.withdrawn", service.withdraw(actor, id)));
            return "redirect:" + to;
        } catch (WorkspaceException e) {
            return refused(e, redirect, to);
        }
    }

    // ------------------------------------------------------------------ comments and sentences

    @PostMapping("/review/{id}/comments")
    public String comment(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        Actor actor = actor(user);
        String to = back(params.get("from"), id);
        try {
            String body = params.getOrDefault("body", "");
            UUID sentence = uuid(params.get("sentence"));
            if (body.isBlank() && sentence != null) {
                body = store.template(actor.clientId(), sentence).map(ReviewModels.Template::body).orElse("");
            }
            service.comment(actor, id, uuid(params.get("listing")), params.get("column"), body, uuid(params.get("replyTo")));
            redirect.addFlashAttribute("notice", messages.get(params.get("replyTo") == null ? "lrv.comment.saved" : "lrv.reply.saved"));
            return "redirect:" + to + ("review".equals(params.get("from")) ? "#review-comments" : "");
        } catch (WorkspaceException e) {
            return refused(e, redirect, to);
        }
    }

    @PostMapping("/review/{id}/comments/{commentId}/resolve")
    public String resolve(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @PathVariable UUID commentId, @RequestParam Map<String, String> params,
                          RedirectAttributes redirect) {
        Actor actor = actor(user);
        String to = back(params.get("from"), id);
        try {
            boolean resolved = !"false".equals(params.get("resolved"));
            service.resolve(actor, id, commentId, resolved);
            redirect.addFlashAttribute("notice", messages.get(resolved ? "lrv.comment.resolved" : "lrv.comment.reopened"));
            return "redirect:" + to + "#review-comments";
        } catch (WorkspaceException e) {
            return refused(e, redirect, to);
        }
    }

    @PostMapping({"/review/{id}/sentences", "/review/{id}/sentences/{sentenceId}"})
    public String sentence(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @PathVariable(required = false) UUID sentenceId,
                           @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        Actor actor = actor(user);
        String to = "/console/workspace/review/" + id;
        try {
            if (sentenceId == null) {
                service.addSentence(actor, uuid(params.get("project")), params.get("body"));
                redirect.addFlashAttribute("notice", messages.get("lrv.sentence.saved"));
            } else if (params.containsKey("delete")) {
                service.removeSentence(actor, sentenceId);
                redirect.addFlashAttribute("notice", messages.get("lrv.sentence.removed"));
            } else {
                service.changeSentence(actor, sentenceId, params.get("body"));
                redirect.addFlashAttribute("notice", messages.get("lrv.sentence.saved"));
            }
            return "redirect:" + to + "#review-sentences";
        } catch (WorkspaceException e) {
            return refused(e, redirect, to);
        }
    }

    // ------------------------------------------------------------------ what a person was told

    @GetMapping("/notifications")
    public String notifications(@AuthenticationPrincipal ConsoleUser user, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        if (!console.anyRequired(actor)) {
            throw notFound();
        }
        Set<UUID> projects = access.projects().visibleProjects(actor).stream().map(p -> p.id()).collect(Collectors.toSet());
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<NoticeLine> lines = new ArrayList<>();
        for (ReviewModels.Notice n : store.notices(actor.clientId(), actor.accountId(), projects, 100)) {
            String who = n.actorId() == null ? messages.get("lrv.person.gone") : emails.getOrDefault(n.actorId(), messages.get("lrv.person.gone"));
            lines.add(new NoticeLine(n.id(), messages.get("lrv.notice." + n.kind().name().toLowerCase(Locale.ROOT), who, n.rows(), n.comments()), n.sku(),
                    n.accountName(), "/console/workspace/families/" + n.rootListingId(), ConsoleDates.dateTime(messages, n.createdAt()), n.createdAt().toString(),
                    n.readAt() == null, n.kind().name().toLowerCase(Locale.ROOT)));
        }
        model.addAttribute("notices", lines);
        model.addAttribute("unread", lines.stream().filter(NoticeLine::unread).count());
        model.addAttribute("preference", store.preference(actor.clientId(), actor.accountId()));
        model.addAttribute("reviews", !console.reviewable(actor, null).isEmpty());
        return "console/review-notices";
    }

    @PostMapping("/notifications/read")
    public String read(@AuthenticationPrincipal ConsoleUser user, RedirectAttributes redirect) {
        Actor actor = actor(user);
        redirect.addFlashAttribute("notice", messages.get("lrv.notices.read", store.markRead(actor.clientId(), actor.accountId())));
        return "redirect:/console/workspace/notifications";
    }

    @PostMapping("/notifications/preferences")
    public String preferences(@AuthenticationPrincipal ConsoleUser user, @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        Actor actor = actor(user);
        store.putPreference(actor.clientId(), actor.accountId(), new Preference(params.containsKey("email"), params.containsKey("digest")));
        redirect.addFlashAttribute("notice", messages.get("lrv.prefs.saved"));
        return "redirect:/console/workspace/notifications";
    }
}
