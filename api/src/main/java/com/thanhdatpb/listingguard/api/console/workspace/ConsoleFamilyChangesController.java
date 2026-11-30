package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.project.ProjectViews;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceListingController.DiffRow;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Page;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges.Pending;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyDiffs;
import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * The screen "changes not exported yet" (ADR-070 §5): one row for each set (or listing that stands alone) of the project chosen that has children new, changed or stopped since
 * its last export, with the number of each, the status of the set, when it was last exported and who is responsible; open a row to see, child by child, what is not what it was
 * in the version that was exported. A set of a project the person does not see is not listed. Several sets of one account are chosen and sent to the export of ADR-070 §4 with
 * the scope "changed". Every page is {@code no-store}; every value goes through {@code th:text}.
 */
@Controller
@RequestMapping("/console/workspace/changes")
@VariationsEnabled
public class ConsoleFamilyChangesController {

    /** The rows a page of the screen lists. */
    static final int PAGE_SIZE = 25;
    private static final String PAGE = "console/family-changes";

    /** One row of the screen. */
    public record Row(UUID rootId, String key, String account, boolean amazon, String title, int children, int added, int changed, int stopped, String statusCode,
                      String statusLabel, String lastExport, String owner, boolean single, boolean orphan, String href, String diffHref, String reviewText,
                      boolean reviewPending) {
    }

    /** One child of an opened row: what it is and, when it changed, what differs from the export. */
    public record DiffView(UUID id, String sku, boolean parent, String kind, String kindLabel, boolean found, Long version, List<DiffRow> rows, String href) {
    }

    private final WorkspaceAccess access;
    private final FamilyChanges changes;
    private final FamilyDiffs diffs;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;

    public ConsoleFamilyChangesController(WorkspaceAccess access, FamilyChanges changes, FamilyDiffs diffs, ConsoleAccountRoles roles, ConsoleMessages messages) {
        this.access = access;
        this.changes = changes;
        this.diffs = diffs;
        this.roles = roles;
        this.messages = messages;
    }

    /** The review (ADR-072); absent while it is off, and then the page is what it was. */
    private org.springframework.beans.factory.ObjectProvider<ReviewConsole> reviewProvider;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReviewViews(org.springframework.beans.factory.ObjectProvider<ReviewConsole> review) {
        this.reviewProvider = review;
    }

    private ReviewConsole review() {
        return reviewProvider == null ? null : reviewProvider.getIfAvailable();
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

    @GetMapping
    public String page(@AuthenticationPrincipal ConsoleUser user, @RequestParam Map<String, String> params, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        var scope = access.scope(actor, params.get("project"));
        Set<UUID> projects = scope.map(ProjectAccess.Scope::effective).orElse(null);
        String owner = params.getOrDefault("owner", "");
        UUID ownerId = "me".equals(owner) ? actor.accountId() : uuid(owner);
        UUID accountId = uuid(params.get("account"));
        int number = 1;
        try {
            number = Math.max(1, Integer.parseInt(params.getOrDefault("page", "1")));
        } catch (NumberFormatException ignored) {
            // an unreadable page number is the first page
        }
        List<SellerAccount> visible = (scope.isEmpty() ? access.accounts(actor) : access.accounts(actor).stream().filter(a -> projects == null || projects.contains(a.projectId())).toList());
        if (accountId != null && visible.stream().noneMatch(a -> a.id().equals(accountId))) {
            // an account the person does not see is not a filter: it is a 404, like any page of it
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Page<Pending> found = changes.pending(actor.clientId(), projects, accountId, ownerId, number, PAGE_SIZE);
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        Map<UUID, SellerAccount> byId = new java.util.HashMap<>();
        visible.forEach(a -> byId.put(a.id(), a));
        // ADR-072: how many rows of each set are approved and how many wait, in one statement for the page
        var reviewCounts = review() == null ? Map.<String, com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.UnitCounts>of()
                : review().counts(actor, found.items().stream().map(Pending::accountId).toList(), found.items().stream().map(Pending::key).toList());
        List<Row> rows = new ArrayList<>();
        for (Pending p : found.items()) {
            var counted = reviewCounts.get(p.accountId() + "|" + p.key());
            SellerAccount account = byId.get(p.accountId());
            if (account == null || p.rootId() == null) {
                continue;
            }
            rows.add(new Row(p.rootId(), p.key(), account.name(), account.marketplace() == Marketplace.AMAZON, p.title(), p.children(), p.added(), p.changed(), p.stopped(),
                    p.status() == null ? "none" : p.status().name().toLowerCase(Locale.ROOT), p.status() == null ? messages.get("workspace.changes.status.none") : labels.status(p.status()),
                    p.lastExportedAt() == null ? "" : ConsoleDates.dateTime(messages, p.lastExportedAt()), p.ownerId() == null ? "" : emails.getOrDefault(p.ownerId(), ""),
                    p.single(), p.orphan(), p.single() ? "/console/workspace/listings/" + p.rootId() : "/console/workspace/families/" + p.rootId(),
                    "/console/workspace/changes/diff?member=" + p.rootId(),
                    counted == null ? null : messages.get("lrv.changes.counts", counted.approved(), counted.unapproved()),
                    counted != null && p.status() != null && ReviewConsole.changesPending(p.status(), counted.unapproved())));
        }
        scope.ifPresent(s -> ProjectViews.fill(model, s, "/console/workspace/changes", messages));
        model.addAttribute("rows", rows);
        model.addAttribute("total", found.total());
        model.addAttribute("pageNumber", number);
        model.addAttribute("pages", found.pages());
        model.addAttribute("pageSize", PAGE_SIZE);
        model.addAttribute("accounts", visible);
        model.addAttribute("filterAccount", accountId == null ? "" : accountId.toString());
        model.addAttribute("filterOwner", owner);
        model.addAttribute("owners", emails);
        model.addAttribute("filtered", accountId != null || !owner.isEmpty());
        model.addAttribute("project", params.getOrDefault("project", ""));
        model.addAttribute("prevHref", href(params, number - 1));
        model.addAttribute("nextHref", href(params, number + 1));
        model.addAttribute("sameAccount", rows.stream().filter(Row::amazon).map(Row::account).distinct().count() <= 1);
        return PAGE;
    }

    private static String href(Map<String, String> params, int page) {
        org.springframework.web.util.UriComponentsBuilder href = org.springframework.web.util.UriComponentsBuilder.fromPath("/console/workspace/changes");
        for (String name : List.of("project", "account", "owner")) {
            String value = params.get(name);
            if (value != null && !value.isBlank()) {
                href.queryParam(name, value);
            }
        }
        if (page > 1) {
            href.queryParam("page", page);
        }
        return href.build().encode().toUriString();
    }

    // ------------------------------------------------------------------ one set opened

    /** What each row of one set changed since its export (htmx fills the opened row with it; without a script it is a page). */
    @GetMapping("/diff")
    public String diff(@AuthenticationPrincipal ConsoleUser user, @RequestParam("member") UUID member, @RequestHeader(value = "HX-Request", required = false) String htmx,
                       Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        List<FamilyDiffs.RowDiff> found;
        try {
            found = diffs.diff(actor, member);
        } catch (WorkspaceException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        List<DiffView> views = new ArrayList<>();
        for (FamilyDiffs.RowDiff row : found) {
            List<DiffRow> rows = new ArrayList<>();
            row.changes().forEach(c -> rows.add(new DiffRow(c.header(), c.before(), c.after(), true)));
            views.add(new DiffView(row.id(), row.sku(), row.parent(), row.kind(), messages.get("workspace.changes.kind." + row.kind()), row.found(), row.version(), rows,
                    "/console/workspace/families/" + member + "#row-" + row.id()));
        }
        model.addAttribute("diffs", views);
        model.addAttribute("member", member);
        return htmx != null ? PAGE + " :: diff" : "console/family-changes-diff";
    }
}
