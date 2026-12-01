package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleFeedbackSupport;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceListingController.DiffRow;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceListingController.GateView;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceListingController.Tab;
import com.thanhdatpb.listingguard.api.workspace.ListingHistory;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.HistorySnapshot;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.AuditView;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.family.FamiliesEnabled;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.FamilyConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowFailure;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowInput;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Save;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.SaveResult;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.SavedListing;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.StatusAborted;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.StatusResult;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyOps;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyProperties;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import com.thanhdatpb.listingguard.api.workspace.family.WorkspaceFamilies;
import com.thanhdatpb.listingguard.api.workspace.page.DraftCheckLimiter;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The page of an Amazon product family (ADR-069): a grid with a row for the parent and each child, edited and saved as one, with the checks, the operations on a
 * column (the same value for every child, a cell copied to the family, a template of text), the gate and the status of the family, its history and its clone. It
 * answers for any listing of the family: the address of a child goes to the page of the family and the row of that child. A family of a project the person does not
 * see is a 404. The save is {@link FamilyService#save} (which goes through the editor for each listing), the test of unsaved text is {@link DraftChecker}, what each
 * person may do is {@link WorkspaceAccess}. Every page is {@code no-store}: it shows listing text; every value is printed by the template with {@code th:text}.
 */
@Controller
@RequestMapping("/console/workspace")
@FamiliesEnabled
public class ConsoleWorkspaceFamilyController {

    /** Somebody opened the address of a listing that is not the page of its family: go there. */
    static final class Redirect extends RuntimeException {

        private final String target;

        Redirect(String target) {
            super(target, null, false, false);
            this.target = target;
        }
    }

    /** What an operation on the grid is about to do, for the person to read before they say yes. */
    record Preview(String op, String key, String row, String value, String template, String column, String rowSku, List<FamilyOps.Change> shown, int total,
                   int more, List<ProblemView> problems, boolean canApply, int rows) {
    }

    record ProblemView(String sku, String text) {
    }

    /** A save of a family on the history page. */
    record SaveRow(UUID id, String kind, String detail, String who, String when, int changed, int unchanged, String href, boolean open) {
    }

    record ChangeRow(String header, String target, String before, String after) {
    }

    /** What one save did to one listing: the columns that changed, or the new status. */
    record ChildChange(UUID id, String sku, String kind, String status, boolean gone, List<ChangeRow> changes) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final FamilyService service;
    private final FamilyPageViews views;
    private final WorkspaceFamilies store;
    private final FamilyProperties properties;
    private final ListingHistory history;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final ConsoleFeedbackSupport feedbackSupport;
    private final ObjectProvider<DraftChecker> draftChecker;
    private final ObjectProvider<AuditStore> auditStore;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ObjectProvider<WorkspaceFindingFeedback> findingFeedback;
    private final ListingStatusService statusService;
    private final Clock clock;

    public ConsoleWorkspaceFamilyController(WorkspaceAccess access, WorkspaceTemplates templates, WorkspaceListings listings, FamilyService service,
                                            FamilyPageViews views, WorkspaceFamilies store, FamilyProperties properties, ListingHistory history,
                                            ConsoleAccountRoles roles, ConsoleMessages messages, ConsoleFeedbackSupport feedbackSupport,
                                            ObjectProvider<DraftChecker> draftChecker, ObjectProvider<AuditStore> auditStore,
                                            ObjectProvider<WorkspaceAuditViews> auditViews, ObjectProvider<WorkspaceFindingFeedback> findingFeedback,
                                            ListingStatusService statusService, Clock clock) {
        this.access = access;
        this.templates = templates;
        this.listings = listings;
        this.service = service;
        this.views = views;
        this.store = store;
        this.properties = properties;
        this.history = history;
        this.roles = roles;
        this.messages = messages;
        this.feedbackSupport = feedbackSupport;
        this.draftChecker = draftChecker;
        this.auditStore = auditStore;
        this.auditViews = auditViews;
        this.findingFeedback = findingFeedback;
        this.statusService = statusService;
        this.clock = clock;
    }

    /** What ADR-070 adds to the page (the marks of the rows, the head, the buttons); null while the variations are off, and then the page is what it was. */
    private ObjectProvider<FamilyVariationViews> variationViews;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setVariationViews(ObjectProvider<FamilyVariationViews> variationViews) {
        this.variationViews = variationViews;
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

    @ExceptionHandler(Redirect.class)
    String redirect(Redirect redirect) {
        return "redirect:" + redirect.target;
    }

    // ------------------------------------------------------------------ which family

    /** The query of the list the person came from, kept on the links of the page so "back" is that list; {@code focus} says which row to scroll to. */
    private static String query(Map<String, String> params, String focus) {
        String list = ConsoleWorkspaceListingController.listQuery(params);
        String keep = list.isEmpty() ? "" : list.replace("&nav=1", "").replace("?nav=1", "");
        if (focus == null) {
            return keep;
        }
        return keep + (keep.contains("?") ? "&" : "?") + "focus=" + focus;
    }

    /**
     * The family a listing is in, as the page of that family: the address of a listing names it, and an address that is not the page of its family goes there with
     * the row to scroll to. An Amazon listing that stands alone goes to its own page, anything else the person may not see is a 404.
     */
    private Family family(Actor actor, UUID id, Map<String, String> params) {
        Listing listing = access.listing(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Optional<Family> family = service.familyOf(actor, listing);
        if (family.isEmpty()) {
            throw new Redirect("/console/workspace/listings/" + id);
        }
        if (!family.get().rootId().equals(id)) {
            throw new Redirect("/console/workspace/families/" + family.get().rootId() + query(params, id.toString()));
        }
        return family.get();
    }

    /**
     * The address a listing of a family goes to (the page of its family, scrolled to its row), with the list the person came from, or empty when the listing is not
     * in a family. The pages that were the listing's (its detail page, its editor) hand over here.
     */
    public Optional<String> addressOf(Actor actor, Listing listing, Map<String, String> params) {
        return service.familyOf(actor, listing).map(family -> "/console/workspace/families/" + family.rootId()
                + query(params, family.rootId().equals(listing.id()) ? null : listing.id().toString()));
    }

    /** The same for the old editor address: the notice of the redirect that brought the person is kept, as the page of a listing keeps it. */
    public String redirectFrom(String address, HttpServletRequest request, RedirectAttributes redirect) {
        var flash = org.springframework.web.servlet.support.RequestContextUtils.getInputFlashMap(request);
        if (flash != null) {
            flash.forEach((name, value) -> redirect.addFlashAttribute(String.valueOf(name), value));
        }
        return "redirect:" + address;
    }

    private SellerAccount account(Actor actor, Family family) {
        return access.account(actor, family.accountId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    // ------------------------------------------------------------------ what was typed

    /** The values of the grid in a form: {@code v.<listing id>.<column key>} and {@code ver.<listing id>} (the version the page was made from). */
    static FamilyPageViews.Typed typedOf(Map<String, String> params, Family family) {
        java.util.Set<UUID> members = new java.util.HashSet<>();
        family.members().forEach(m -> members.add(m.id()));
        Map<UUID, Map<String, String>> values = new LinkedHashMap<>();
        Map<UUID, Long> versions = new HashMap<>();
        params.forEach((name, value) -> {
            if (value == null) {
                return;
            }
            if (name.startsWith("v.") && name.length() > 2 + 36 + 1 && name.charAt(2 + 36) == '.') {
                UUID id = uuid(name.substring(2, 2 + 36));
                if (id != null && members.contains(id)) {
                    values.computeIfAbsent(id, k -> new LinkedHashMap<>()).put(name.substring(2 + 36 + 1), value);
                }
            } else if (name.startsWith("ver.") && name.length() == 4 + 36) {
                UUID id = uuid(name.substring(4));
                if (id != null && members.contains(id)) {
                    try {
                        versions.put(id, Long.parseLong(value.strip()));
                    } catch (NumberFormatException e) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                    }
                }
            }
        });
        return new FamilyPageViews.Typed(values, versions);
    }

    // ------------------------------------------------------------------ the page

    @GetMapping("/families/{id}")
    public String page(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                       HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Family family = family(actor, id, params);
        fill(model, actor, family, FamilyPageViews.Typed.none(), Map.of(), null, null, params);
        return "console/workspace-family";
    }

    /**
     * What the page needs. {@code typed} are the values a person typed, which the cells show instead of the stored ones; {@code drafts} are the answers of a test of
     * them; {@code preview} is an operation waiting for a yes; {@code conflict} lists the cells two people changed.
     */
    private void fill(Model model, Actor actor, Family family, FamilyPageViews.Typed typed, Map<UUID, DraftChecker.Item> drafts, Preview preview,
                      List<RowConflict> conflict, Map<String, String> params) {
        SellerAccount account = account(actor, family);
        FamilyVariationViews varViews = variationViews == null ? null : variationViews.getIfAvailable();
        // ADR-072: a reviewed set reads the marks, what was approved and whether anybody wrote about it in one statement
        ReviewConsole reviewViews = review();
        com.thanhdatpb.listingguard.api.workspace.review.ReviewStore.PageRows reviewRows = reviewViews != null && reviewViews.required(actor, account.id())
                ? reviewViews.read(actor, family.members()) : null;
        Map<UUID, com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks> marks = varViews == null ? null
                : reviewRows != null ? reviewRows.marks() : varViews.marks(actor, family);
        FamilyPageViews.Page page = views.build(actor, family, account, typed, drafts, params.get("focus"), marks);
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        Listing parent = family.parent();
        Listing first = parent != null ? parent : family.children().get(0);
        boolean canEditParent = parent != null && access.canEdit(actor, parent.accountId(), parent.ownerAccountId());
        String back = "/console/workspace" + ConsoleWorkspaceListingController.listQuery(params).replace("&nav=1", "").replace("?nav=1", "");
        String here = "/console/workspace/families/" + family.rootId();
        Map<UUID, String> emails = page.emails();
        // FLAT-1: who changed the set last and when, from the history of all its members (one statement)
        model.addAttribute("lastChange", labels.lastChange(listings.lastChange(actor.clientId(), family.members().stream().map(Listing::id).toList()), emails));
        model.addAttribute("family", family);
        model.addAttribute("page", page);
        model.addAttribute("account", account);
        model.addAttribute("marketplaceLabel", labels.marketplace(account.marketplace()));
        model.addAttribute("brandName", account.brand());
        model.addAttribute("title", family.parentSku());
        model.addAttribute("rootId", family.rootId());
        model.addAttribute("parentTitle", parent == null ? null : parent.title());
        model.addAttribute("statusCode", parent == null ? "none" : parent.status().name().toLowerCase(Locale.ROOT));
        model.addAttribute("statusLabel", parent == null ? null : labels.status(parent.status()));
        model.addAttribute("orphan", family.orphan());
        model.addAttribute("canEdit", page.anyEditable());
        model.addAttribute("canStatus", canEditParent);
        model.addAttribute("canOwner", access.canChangeOwner(actor, account.id()));
        model.addAttribute("canOpenGate", access.canOpenGate(actor, account.id()));
        model.addAttribute("canClone", parent != null && access.can(actor, Operation.IMPORT, account.id(), null));
        model.addAttribute("canExport", access.can(actor, Operation.EXPORT, account.id(), parent == null ? null : parent.ownerAccountId()));
        model.addAttribute("canCheck", page.anyEditable() && draftChecker.getIfAvailable() != null && page.auditOn());
        model.addAttribute("ownerId", parent == null ? null : parent.ownerAccountId());
        model.addAttribute("owners", emails);
        model.addAttribute("exportIds", family.members().stream().map(Listing::id).toList());
        model.addAttribute("preview", preview);
        model.addAttribute("conflict", conflict == null ? null : conflictView(conflict));
        model.addAttribute("typed", typed.values().isEmpty() ? null : Boolean.TRUE);
        model.addAttribute("error", model.getAttribute("error"));
        model.addAttribute("back", back);
        model.addAttribute("hereQuery", query(params, null));
        model.addAttribute("trail", List.of(new String[] {messages.get("workspace.detail.back"), back}, new String[] {family.parentSku(), null}));
        FamilyVariationViews.View fv = varViews == null ? null : varViews.build(actor, family, account, marks);
        List<Tab> tabs = new ArrayList<>(List.of(new Tab(messages.get("workspace.page.tab.content"), here + query(params, null), null),
                new Tab(messages.get("workspace.page.tab.history"), here + "/history", null)));
        if (fv != null && !family.orphan()) {
            tabs.add(new Tab(messages.get("workspace.customize.tab"), here + "/customize", null));
        }
        model.addAttribute("fv", fv);
        if (reviewRows != null) {
            Map<String, String> headers = new java.util.HashMap<>();
            page.choices().forEach(f -> headers.put(f.key(), f.header().isBlank() ? f.key() : f.header()));
            java.util.Set<String> shownColumns = page.cols().stream().map(FamilyPageViews.Col::key).collect(java.util.stream.Collectors.toSet());
            model.addAttribute("rv", reviewViews.panel(actor, new com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Unit(family.accountId(),
                            family.parentSku(), parent, family.members()), reviewRows, emails, (row, column) -> headers.getOrDefault(column, column),
                    (row, column) -> column != null && shownColumns.contains(column) ? ReviewConsole.anchor(row, column) : "row-" + row));
        }
        model.addAttribute("pageTabs", tabs);
        model.addAttribute("focus", params.get("focus"));
        model.addAttribute("ruleFilter", params.get("rule"));
        model.addAttribute("gateView", new GateView(statusService.gateActive(), !statusService.auditActive(), page.gate().isEmpty(), page.gate().stream().anyMatch(g -> g.opened()),
                List.of(), null, parent == null ? "NONE" : page.verdicts().get(parent.id()).state()));
        model.addAttribute("previewRows", properties.previewRows());
        model.addAttribute("choiceList", page.choices().stream().map(f -> new String[] {f.key(), f.header().isBlank() ? f.key() : f.header(),
                f.target() == null ? "" : labels.target(f.target()), page.chosen().contains(f.key()) ? "1" : ""}).toList());
        model.addAttribute("defaultTargets", FamilyPageViews.DEFAULT_TARGETS);
        model.addAttribute("choiceDefault", page.choices().stream().filter(f -> f.target() != null && FamilyPageViews.DEFAULT_TARGETS.contains(f.target()))
                .map(f -> f.key()).toList());
        model.addAttribute("sku", first.sku());
        Map<UUID, String> skuOf = new LinkedHashMap<>();
        family.members().forEach(m -> skuOf.put(m.id(), m.sku()));
        model.addAttribute("skuOf", skuOf);
        model.addAttribute("maxCheck", DraftChecker.MAX_LISTINGS);
        model.addAttribute("updated", ConsoleDates.dateTime(messages, family.members().stream().map(Listing::updatedAt).max(java.util.Comparator.naturalOrder()).orElse(first.updatedAt())));
        model.addAttribute("history", here + "/history");
    }

    private List<Map<String, Object>> conflictView(List<RowConflict> conflict) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RowConflict row : conflict) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("sku", row.sku());
            view.put("id", row.listingId());
            view.put("theirs", row.cells().stream().filter(c -> c.theirsChanged()).map(c -> new DiffRow(c.header(), c.base(), c.theirs(), true)).toList());
            view.put("mine", row.cells().stream().map(c -> new DiffRow(c.header(), c.base(), c.yours(), true)).toList());
            rows.add(view);
        }
        return rows;
    }

    // ------------------------------------------------------------------ save

    @PostMapping("/families/{id}")
    public String save(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                       RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Family family = family(actor, id, params);
        FamilyPageViews.Typed typed = typedOf(params, family);
        List<RowInput> inputs = new ArrayList<>();
        for (Listing member : family.members()) {
            Long version = typed.versions().get(member.id());
            if (version == null) {
                if (typed.values().containsKey(member.id())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                }
                continue;
            }
            inputs.add(new RowInput(member.id(), version, typed.values().getOrDefault(member.id(), Map.of())));
        }
        try {
            SaveResult saved = service.save(actor, family.rootId(), inputs);
            redirect.addFlashAttribute("notice", saved.changed() == 0 ? messages.get("workspace.family.saved.none")
                    : messages.get(saved.revertedToDraft() ? "workspace.family.saved.draft" : "workspace.family.saved", saved.changed(), saved.unchanged()));
            return "redirect:/console/workspace/families/" + family.rootId() + query(params, null);
        } catch (FamilyConflict conflict) {
            response.setStatus(HttpStatus.CONFLICT.value());
            Family fresh = service.family(actor, family.rootId()).orElse(family);
            // the versions stay the ones the page was made from, so a second save of the same text is refused again until the person has reloaded
            fill(model, actor, fresh, typed, Map.of(), null, conflict.rows(), params);
            return "console/workspace-family";
        } catch (RowFailure failure) {
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            model.addAttribute("error", messages.get("workspace.family.error.row", failure.sku(), new WorkspaceLabels(messages).error(failure.code())));
            fill(model, actor, family, typed, Map.of(), null, null, params);
            return "console/workspace-family";
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            model.addAttribute("error", new WorkspaceLabels(messages).error(e.code()));
            fill(model, actor, family, typed, Map.of(), null, null, params);
            return "console/workspace-family";
        }
    }

    // ------------------------------------------------------------------ the test of unsaved text

    @PostMapping("/families/{id}/check")
    public String check(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                        HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        DraftChecker checker = draftChecker.getIfAvailable();
        Family family = family(actor, id, params);
        if (checker == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        FamilyPageViews.Typed typed = typedOf(params, family);
        if (family.members().stream().noneMatch(m -> access.canEdit(actor, m.accountId(), m.ownerAccountId()))) {
            // nothing of the family is the person's to change, so there is nothing for them to test
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        List<DraftChecker.Draft> drafts = new ArrayList<>();
        for (Listing member : family.members()) {
            Map<String, String> row = typed.values().get(member.id());
            if (row == null || !access.canEdit(actor, member.accountId(), member.ownerAccountId())) {
                continue;
            }
            boolean changed = false;
            for (Map.Entry<String, String> cell : row.entrySet()) {
                changed |= !normalized(cell.getValue()).equals(normalized(member.data().getOrDefault(cell.getKey(), "")));
            }
            if (changed) {
                drafts.add(new DraftChecker.Draft(member.id(), row));
            }
        }
        Map<UUID, DraftChecker.Item> items = new LinkedHashMap<>();
        if (drafts.isEmpty()) {
            model.addAttribute("notice", messages.get("workspace.family.check.none"));
        } else {
            try {
                checker.check(actor, drafts).items().forEach(item -> items.put(item.listingId(), item));
                model.addAttribute("notice", messages.get("workspace.family.check.done", items.size()));
            } catch (DraftCheckLimiter.Limited e) {
                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()));
                model.addAttribute("error", messages.get("workspace.page.check.limited", e.retryAfterSeconds()));
            } catch (WorkspaceException e) {
                response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
                model.addAttribute("error", new WorkspaceLabels(messages).error(e.code()));
            }
        }
        fill(model, actor, family, typed, items, null, null, params);
        return "console/workspace-family";
    }

    private static String normalized(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    // ------------------------------------------------------------------ the operations on a column

    /**
     * The same value for every child, a cell copied to the family, or a template of text for a column (ADR-069 §3). The first answer is a preview: what would change,
     * cell by cell, and what could not be filled; nothing is changed. {@code step=apply} puts the values into the grid (still not saved: the person saves or tests
     * as with anything typed), {@code step=cancel} drops the preview.
     */
    @PostMapping("/families/{id}/ops")
    public String ops(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                      HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Family family = family(actor, id, params);
        FamilyPageViews.Typed typed = typedOf(params, family);
        if (family.members().stream().noneMatch(m -> access.canEdit(actor, m.accountId(), m.ownerAccountId()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        SellerAccount account = account(actor, family);
        FamilyPageViews.Shown shown = views.shown(actor, family, account);
        // the answer of the preview carries what it was about as hidden fields; a button pressed now names a new operation, whatever the hidden ones say
        String step = params.getOrDefault("step", "preview");
        boolean confirm = "apply".equals(step) || "cancel".equals(step);
        if (!confirm) {
            step = "preview";
        }
        String op = confirm ? params.get("op") : null;
        String key = confirm ? params.get("okey") : null;
        String row = confirm ? params.get("orow") : null;
        String value = confirm ? params.getOrDefault("ovalue", "") : "";
        String template = confirm ? params.getOrDefault("otemplate", "") : "";
        if (op == null) {
            // the button that was pressed names the operation: a column's own button, the template form, the copy of a cell
            for (String name : params.keySet()) {
                if (name.startsWith("opc.")) {
                    op = "common";
                    key = name.substring(4);
                    value = params.getOrDefault("common." + key, "");
                }
            }
            if (op == null && params.containsKey("opp")) {
                op = "pattern";
                key = params.get("pkey");
                template = params.getOrDefault("ptemplate", "");
            }
            if (op == null && params.get("acell") != null && !params.get("acell").isBlank()) {
                op = "cell";
                String cell = params.get("acell");
                row = cell.length() > 37 ? cell.substring(0, 36) : cell;
                key = cell.length() > 37 ? cell.substring(37) : "";
            }
        }
        if (op == null || "cancel".equals(step) || key == null) {
            if (op == null && !"cancel".equals(step)) {
                model.addAttribute("error", messages.get("workspace.family.op.none"));
            }
            fill(model, actor, family, typed, Map.of(), null, null, params);
            return "console/workspace-family";
        }
        final String column = key;
        ListingColumn target = shown.shown().stream().filter(f -> f.key().equals(column)).findFirst()
                .map(f -> new ListingColumn(f.key(), f.header().isBlank() ? f.key() : f.header())).orElse(null);
        if (target == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        List<FamilyOps.Row> rows = FamilyPageViews.opRows(family, shown.shown(), typed);
        Map<String, String> names = FamilyOps.names(shown.shown().stream().map(f -> new FamilyOps.Column(f.key(), f.header(), f.target())).toList());
        FamilyOps.Plan plan;
        String rowSku = "";
        switch (op) {
            case "common" -> plan = FamilyOps.common(rows, key, value);
            case "cell" -> {
                UUID source = uuid(row);
                plan = FamilyOps.cell(rows, source, key);
                rowSku = rows.stream().filter(r -> r.id().equals(source)).map(FamilyOps.Row::sku).findFirst().orElse("");
            }
            case "pattern" -> plan = FamilyOps.pattern(rows, key, template, names);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        // the cells a person cannot change are never in the plan
        Map<UUID, Boolean> may = new HashMap<>();
        for (Listing member : family.members()) {
            may.put(member.id(), access.canEdit(actor, member.accountId(), member.ownerAccountId()) && member.templateId().equals(shown.template().id()));
        }
        List<FamilyOps.Change> changes = plan.changes().stream().filter(c -> may.getOrDefault(c.rowId(), false)).toList();
        List<ProblemView> problems = new ArrayList<>();
        for (FamilyOps.Problem problem : plan.problems()) {
            problems.add(new ProblemView(problem.sku(), messages.get("workspace.family.problem." + problem.code(), problem.name())));
        }
        if (changes.size() < plan.changes().size()) {
            problems.add(new ProblemView("", messages.get("workspace.family.problem.readonly", plan.changes().size() - changes.size())));
        }
        if ("apply".equals(step)) {
            Map<UUID, Map<String, String>> values = new LinkedHashMap<>();
            typed.values().forEach((rowId, cells) -> values.put(rowId, new LinkedHashMap<>(cells)));
            // the grid posts every cell, so a row that has none typed gets the stored values of the shown columns first, and then the new ones
            for (FamilyOps.Row r : rows) {
                values.computeIfAbsent(r.id(), k -> new LinkedHashMap<>(r.values()));
            }
            for (FamilyOps.Change change : changes) {
                values.get(change.rowId()).put(change.key(), change.after());
            }
            FamilyPageViews.Typed applied = new FamilyPageViews.Typed(values, typed.versions());
            model.addAttribute("notice", messages.get("workspace.family.op.applied", changes.size()));
            fill(model, actor, family, applied, Map.of(), null, null, params);
            return "console/workspace-family";
        }
        int shownMax = properties.previewRows();
        Preview preview = new Preview(op, key, row == null ? "" : row, value, template, target.header(), rowSku, changes.stream().limit(shownMax).toList(), changes.size(),
                Math.max(0, changes.size() - shownMax), problems, !changes.isEmpty(), plan.rows());
        fill(model, actor, family, typed, Map.of(), preview, null, params);
        return "console/workspace-family";
    }

    private record ListingColumn(String key, String header) {
    }

    // ------------------------------------------------------------------ the columns of the grid

    @PostMapping("/families/{id}/columns")
    public String columns(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params,
                          @RequestParam(name = "col", required = false) List<String> chosen, RedirectAttributes redirect) {
        Actor actor = actor(user);
        Family family = family(actor, id, params);
        SellerAccount account = account(actor, family);
        FamilyPageViews.Shown shown = views.shown(actor, family, account);
        List<String> allowed = shown.choices().stream().map(f -> f.key()).toList();
        List<String> keep = new ArrayList<>();
        if (chosen != null) {
            for (String key : chosen) {
                if (allowed.contains(key) && !keep.contains(key)) {
                    keep.add(key);
                }
            }
        }
        store.putPref(actor.clientId(), actor.accountId(), FamilyPageViews.columnsKey(shown.template().id()), FamilyPageViews.encode(keep));
        redirect.addFlashAttribute("notice", messages.get("workspace.family.columns.saved"));
        return "redirect:/console/workspace/families/" + family.rootId() + query(params, null);
    }

    // ------------------------------------------------------------------ status and person responsible

    @PostMapping("/families/{id}/status")
    public String status(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        Actor actor = actor(user);
        Family family = family(actor, id, params);
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        try {
            if ("draft".equals(params.get("to"))) {
                int moved = service.markDraft(actor, family.rootId());
                redirect.addFlashAttribute("notice", messages.get("workspace.family.status.draft", moved));
            } else {
                StatusResult result = service.markReady(actor, family.rootId(), params.containsKey("open"), params.get("reason"));
                if (result.moved()) {
                    redirect.addFlashAttribute("notice", messages.get(result.opened() ? "workspace.family.status.ready.opened" : "workspace.family.status.ready"));
                } else {
                    redirect.addFlashAttribute("error", messages.get("workspace.family.status.blocked", result.blockers().size()));
                }
            }
        } catch (StatusAborted aborted) {
            redirect.addFlashAttribute("error", messages.get("workspace.family.status.aborted", aborted.outcomes().stream()
                    .filter(o -> o.result() != ListingStatusService.Result.MOVED && o.result() != ListingStatusService.Result.MOVED_OPENED).map(o -> o.sku())
                    .collect(java.util.stream.Collectors.joining(", "))));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            redirect.addFlashAttribute("error", labels.error(e.code()));
        } catch (com.thanhdatpb.listingguard.api.workspace.ListingEditor.VersionConflict e) {
            redirect.addFlashAttribute("error", messages.get("workspace.detail.conflict"));
        }
        return "redirect:/console/workspace/families/" + family.rootId() + query(params, null);
    }

    @PostMapping("/families/{id}/owner")
    public String owner(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        Actor actor = actor(user);
        Family family = family(actor, id, params);
        UUID owner = uuid(params.get("owner"));
        if (owner != null && !roles.emails(actor.clientId()).containsKey(owner)) {
            redirect.addFlashAttribute("error", new WorkspaceLabels(messages).error("owner.unknown"));
            return "redirect:/console/workspace/families/" + family.rootId();
        }
        try {
            int written = service.changeOwner(actor, family.rootId(), owner);
            redirect.addFlashAttribute("notice", messages.get("workspace.family.owner.saved", written));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            redirect.addFlashAttribute("error", new WorkspaceLabels(messages).error(e.code()));
        } catch (com.thanhdatpb.listingguard.api.workspace.ListingEditor.VersionConflict e) {
            redirect.addFlashAttribute("error", messages.get("workspace.detail.conflict"));
        }
        return "redirect:/console/workspace/families/" + family.rootId();
    }

    // ------------------------------------------------------------------ what the list and the grid ask for with htmx

    /** The children of a family as rows under its row in the list (ADR-069 §2). */
    @GetMapping("/families/{id}/rows")
    public String rows(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Family family = family(actor, id, Map.of());
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        AuditStore audits = auditStore.getIfAvailable();
        WorkspaceAuditViews audit = auditViews.getIfAvailable();
        Map<UUID, AuditView> views = audits == null ? Map.of() : audits.views(actor.clientId(), family.children().stream().map(Listing::id).toList());
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Listing child : family.children()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", child.id());
            row.put("sku", child.sku());
            row.put("title", child.title());
            row.put("status", child.status().name().toLowerCase(Locale.ROOT));
            row.put("statusLabel", labels.status(child.status()));
            row.put("owner", child.ownerAccountId() == null ? null : emails.getOrDefault(child.ownerAccountId(), ""));
            row.put("auditCode", audit == null ? null : audit.of(views.get(child.id())).code());
            row.put("auditLabel", audit == null ? null : audit.of(views.get(child.id())).label());
            row.put("updated", ConsoleDates.dateTime(messages, child.updatedAt()));
            rows.add(row);
        }
        model.addAttribute("childRows", rows);
        model.addAttribute("parentRoot", family.rootId());
        model.addAttribute("auditOn", audit != null);
        return "console/workspace-families :: children";
    }

    /** The panel of findings of one row of the grid, from its stored result (a result of the text it has now), loaded when a person opens it. */
    @GetMapping("/families/{id}/findings/{listingId}")
    public String findings(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @PathVariable UUID listingId, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Family family = family(actor, id, Map.of());
        SellerAccount account = account(actor, family);
        Listing listing = family.members().stream().filter(m -> m.id().equals(listingId)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        WorkspaceAuditViews audit = auditViews.getIfAvailable();
        AuditStore audits = auditStore.getIfAvailable();
        if (audit == null || audits == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        AuditStore.AuditAndFindings read = audits.auditAndFindings(actor.clientId(), listingId).orElse(null);
        FamilyPageViews.Shown shown = views.shown(actor, family, account);
        int index = family.members().indexOf(listing);
        RuleProfiles.View profile = audit.profileOf(actor.clientId(), account);
        FindingsPanel panel = null;
        if (read != null && read.audit().inputHash().equals(statusService.inputHash(actor.clientId(), listing))) {
            StoredAudit stored = read.audit();
            panel = audit.panel(listing, account, stored.inputHash(), read.findings(),
                    FamilyPageViews.bindingsFor(index, listing, shown.shown(), Map.of(), shown.template()), profile, false, false, ConsoleDates.dateTime(messages, stored.auditedAt()),
                    audit.state(stored.state()), stored.trademarkRan());
            WorkspaceFindingFeedback feedback = findingFeedback.getIfAvailable();
            feedbackSupport.populateWorkspace(model, actor.accountId(),
                    feedback == null ? null : feedback.mine(actor.clientId(), actor.accountId(), listingId, stored.inputHash(), read.findings()));
        } else {
            feedbackSupport.populateWorkspace(model, actor.accountId(), null);
        }
        model.addAttribute("panel", panel);
        return "console/workspace-family :: rowFindings";
    }

    // ------------------------------------------------------------------ history

    @GetMapping({"/families/{id}/history", "/families/{id}/history/{saveId}"})
    public String history(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @PathVariable(required = false) UUID saveId,
                          @RequestParam Map<String, String> params, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Family family = family(actor, id, params);
        SellerAccount account = account(actor, family);
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        String here = "/console/workspace/families/" + family.rootId();
        List<SaveRow> saves = new ArrayList<>();
        for (Save save : store.saves(actor.clientId(), family.accountId(), family.parentSku(), properties.historyLimit())) {
            saves.add(new SaveRow(save.id(), messages.get("workspace.family.history.kind." + save.kind().toLowerCase(Locale.ROOT)),
                    save.detail() == null ? null : com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.parse(ListingStatus.class, save.detail()).map(labels::status)
                            .orElse(save.detail()),
                    save.savedBy() == null ? null : emails.get(save.savedBy()), ConsoleDates.dateTime(messages, save.savedAt()), save.changed(), save.unchanged(),
                    here + "/history/" + save.id(), save.id().equals(saveId)));
        }
        List<ChildChange> changes = List.of();
        SaveRow open = saves.stream().filter(SaveRow::open).findFirst().orElse(null);
        if (saveId != null) {
            if (open == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            Template template = templates.find(actor.clientId(), (family.parent() != null ? family.parent() : family.children().get(0)).templateId()).orElseThrow();
            List<ChildChange> built = new ArrayList<>();
            for (SavedListing saved : store.savedListings(actor.clientId(), saveId)) {
                HistorySnapshot after = listings.historyEntry(actor.clientId(), saved.listingId(), saved.version()).orElse(null);
                HistorySnapshot before = saved.version() > 0 ? listings.historyEntry(actor.clientId(), saved.listingId(), saved.version() - 1).orElse(null) : null;
                List<ChangeRow> rows = new ArrayList<>();
                if (after != null && before != null && "EDIT".equals(saved.kind())) {
                    ListingHistory.diff(template, before.data(), after.data()).forEach(c -> rows.add(new ChangeRow(c.header(),
                            c.target() == null ? "" : labels.target(c.target()), c.before(), c.after())));
                }
                built.add(new ChildChange(saved.listingId(), saved.sku(), messages.get("workspace.change." + saved.kind().toLowerCase(Locale.ROOT)),
                        after == null ? null : labels.status(after.status()), after == null || ("EDIT".equals(saved.kind()) && before == null), rows));
            }
            changes = built;
        }
        model.addAttribute("family", family);
        model.addAttribute("account", account);
        model.addAttribute("title", family.parentSku());
        model.addAttribute("saves", saves);
        model.addAttribute("openSave", open);
        model.addAttribute("changes", changes);
        model.addAttribute("rootId", family.rootId());
        model.addAttribute("keep", properties.historyLimit());
        String back = "/console/workspace" + ConsoleWorkspaceListingController.listQuery(params).replace("&nav=1", "").replace("?nav=1", "");
        model.addAttribute("trail", List.of(new String[] {messages.get("workspace.detail.back"), back}, new String[] {family.parentSku(), here}, new String[] {messages.get("workspace.page.tab.history"), null}));
        model.addAttribute("pageTabs", List.of(new Tab(messages.get("workspace.page.tab.content"), here, null), new Tab(messages.get("workspace.page.tab.history"), here + "/history", null)));
        return "console/workspace-family-history";
    }
}
