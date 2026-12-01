package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.project.ProjectViews;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.TemplateService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingSummary;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Page;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.AuditView;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The listing workspace's list, detail and "Accounts and templates" pages (ADR-059). The controller exists only while
 * {@code listing-guard.workspace.enabled} is true (without it every path below is a 404). Every account of the client reads everything
 * of the client; only an ADMIN creates or changes a seller account, changes the responsible person or deletes. The role is read from the
 * database at each request. A listing of another client is a 404, never a 403. Every page is {@code no-store}: it shows listing text. All
 * values are printed with {@code th:text}.
 */
@Controller
@RequestMapping("/console/workspace")
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class ConsoleWorkspaceController {

    /** A row of the list. */
    public record Row(UUID id, String sku, boolean child, String title, String account, String marketplace, String role, String status,
                      String statusLabel, String owner, String updated, String parentSku, String auditState, String auditLabel) {

        /** A row of the list as it was before the background audit (ADR-061): the state is "not checked". */
        public Row(UUID id, String sku, boolean child, String title, String account, String marketplace, String role, String status,
                   String statusLabel, String owner, String updated, String parentSku) {
            this(id, sku, child, title, account, marketplace, role, status, statusLabel, owner, updated, parentSku, null, null);
        }
    }

    /** A field of a listing in the order of its template. */
    public record FieldRow(String header, String value, String target, boolean passthrough) {
    }

    public record HistoryRow(long version, String kind, String status, String owner, String changedBy, String when) {
    }

    public record TemplateRow(UUID id, String kind, int version, String format, String file, String sha, String created, boolean hasFile,
                              int columns, boolean current) {
    }

    public record AccountRow(SellerAccount account, String marketplace, String formatLabel, long listings, List<TemplateRow> templates, boolean etsy,
                             boolean manage, String projectName, String brandName) {

        /** A row as it was before the projects (ADR-066): the person may manage it when they are an ADMIN, which the page decides. */
        public AccountRow(SellerAccount account, String marketplace, String formatLabel, long listings, List<TemplateRow> templates, boolean etsy) {
            this(account, marketplace, formatLabel, listings, templates, etsy, true, null, null);
        }
    }

    /** An entry of a select of the accounts page. */
    public record Choice(String value, String label) {
    }

    /** The brands of one project, for the select of a form. */
    public record BrandGroup(String projectId, String project, List<Choice> brands, List<String> names) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceAccounts accounts;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final TemplateService templateService;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    /** The projects (ADR-066); null while they are off, and then the pages are what they were. */
    private ProjectService projects;

    @Autowired(required = false)
    void setProjects(ProjectService projects) {
        this.projects = projects;
    }

    private String projectNameOf(Actor actor, SellerAccount account) {
        return account.projectId() == null ? null : access.projects().visibleProjects(actor).stream()
                .filter(p -> p.id().equals(account.projectId())).map(p -> p.name()).findFirst().orElse(null);
    }

    /** The requirements of the templates (ADR-071); absent while they are off, and then the accounts page has no link to them. */
    private ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> requirements;

    @Autowired
    void setRequirements(ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> requirements) {
        this.requirements = requirements;
    }

    /** The work queue (ADR-073); null while it is off, and then the list has no bulk fix. */
    private com.thanhdatpb.listingguard.api.workspace.queue.QueueService queue;

    @Autowired(required = false)
    void setQueue(com.thanhdatpb.listingguard.api.workspace.queue.QueueService queue) {
        this.queue = queue;
    }

    /** The background audit's parts (ADR-061); empty while the audit is off, and then the pages are what they were. */
    private ObjectProvider<WorkspaceAuditViews> auditViews;
    private ObjectProvider<AuditStore> auditStore;

    /** What the pages show of the release of a listing (ADR-063): the time it was exported, the buttons after an export, the Etsy copy panel. */
    private WorkspaceReleaseViews releaseViews;

    @Autowired
    void setRelease(WorkspaceReleaseViews views) {
        this.releaseViews = views;
    }

    /** The unified page of a listing (ADR-068); null while it is off, and then the detail page is what it was. */
    private ConsoleWorkspaceListingController listingPage;

    @Autowired(required = false)
    void setListingPage(ConsoleWorkspaceListingController page) {
        this.listingPage = page;
    }

    /** The Amazon product families (ADR-069); null while they are off, and then the list and the pages are what they were. */
    private FamilyListViews familyViews;

    @Autowired(required = false)
    void setFamilyViews(FamilyListViews views) {
        this.familyViews = views;
    }

    /** The page of a family (ADR-069); an Amazon parent and an Amazon child open there. Null while the families are off. */
    private ConsoleWorkspaceFamilyController familyPage;

    @Autowired(required = false)
    void setFamilyPage(ConsoleWorkspaceFamilyController page) {
        this.familyPage = page;
    }

    @Autowired
    void setAudit(ObjectProvider<WorkspaceAuditViews> views, ObjectProvider<AuditStore> store) {
        this.auditViews = views;
        this.auditStore = store;
    }

    public ConsoleWorkspaceController(WorkspaceAccess access, WorkspaceAccounts accounts, WorkspaceTemplates templates,
                                      WorkspaceListings listings, TemplateService templateService, ConsoleAccountRoles roles,
                                      ConsoleMessages messages) {
        this.access = access;
        this.accounts = accounts;
        this.templates = templates;
        this.listings = listings;
        this.templateService = templateService;
        this.roles = roles;
        this.messages = messages;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private Actor admin(ConsoleUser user) {
        Actor actor = actor(user);
        if (!access.canManage(actor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return actor;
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

    /** The review (ADR-072); absent while it is off, and then the page is what it was. */
    private org.springframework.beans.factory.ObjectProvider<ReviewConsole> reviewProvider;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReviewViews(org.springframework.beans.factory.ObjectProvider<ReviewConsole> review) {
        this.reviewProvider = review;
    }

    private ReviewConsole review() {
        return reviewProvider == null ? null : reviewProvider.getIfAvailable();
    }

    // ------------------------------------------------------------------ list

    @GetMapping
    public String list(@AuthenticationPrincipal ConsoleUser user, @RequestParam Map<String, String> params, Model model,
                       HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        String owner = params.getOrDefault("owner", "");
        UUID ownerId = "me".equals(owner) ? actor.accountId() : uuid(owner);
        // ADR-066: the projects of the reader (and the one they chose); empty while the projects are off, and then the filter reads the whole client
        Optional<ProjectAccess.Scope> scope = access.scope(actor, params.get("project"));
        ListingFilter filter = new ListingFilter(uuid(params.get("account")),
                WorkspaceTypes.parse(Marketplace.class, params.get("marketplace")).orElse(null),
                WorkspaceTypes.parse(ListingStatus.class, params.get("status")).orElse(null), ownerId, "none".equals(owner),
                params.getOrDefault("q", "").strip()).within(scope.map(ProjectAccess.Scope::effective).orElse(null));
        int pageNumber = 0;
        try {
            pageNumber = Math.max(0, Integer.parseInt(params.getOrDefault("page", "0")));
        } catch (NumberFormatException ignored) {
            // an unreadable page number is the first page
        }
        WorkspaceAuditViews audit = auditViews == null ? null : auditViews.getIfAvailable();
        String check = audit == null ? null : checkFilter(params.get("check"));
        // ADR-069: with the families on and the list by family chosen (the default), a row is a family; otherwise a row is a listing, as it was
        boolean byFamily = familyViews != null && familyViews.byFamily(actor, params.get("view"));
        FamilyListViews.Listing familyList = byFamily ? familyViews.list(actor, filter, check, pageNumber) : null;
        Page<?> page = familyList != null ? familyList.page() : check == null ? listings.list(actor.clientId(), filter, pageNumber)
                : listings.list(actor.clientId(), filter, pageNumber, check);
        @SuppressWarnings("unchecked")
        List<ListingSummary> items = familyList != null ? List.of() : (List<ListingSummary>) page.items();
        Map<UUID, AuditView> auditOf = audit == null ? Map.of()
                : auditStore.getObject().views(actor.clientId(), items.stream().map(ListingSummary::id).toList());
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<Row> rows = new ArrayList<>();
        for (ListingSummary s : items) {
            rows.add(new Row(s.id(), s.sku(), s.parentSku() != null, s.title(), s.accountName(), labels.marketplace(s.marketplace()),
                    labels.role(s.role()), s.status().name().toLowerCase(java.util.Locale.ROOT), labels.status(s.status()),
                    s.ownerAccountId() == null ? null : emails.getOrDefault(s.ownerAccountId(), ""), ConsoleDates.dateTime(messages, s.updatedAt()),
                    s.parentSku(), audit == null ? null : audit.of(auditOf.get(s.id())).code(),
                    audit == null ? null : audit.of(auditOf.get(s.id())).label()));
        }
        List<SellerAccount> sellerAccounts = scope.isEmpty() ? accounts.list(actor.clientId())
                : access.accounts(actor).stream().filter(a -> scope.get().effective().contains(a.projectId())).toList();
        List<String[]> statuses = new ArrayList<>();
        for (ListingStatus status : review() == null ? ListingStatus.classic() : review().statusChoices(actor)) {
            statuses.add(new String[] {status.name(), labels.status(status)});
        }
        model.addAttribute("rows", rows);
        if (familyViews != null) {
            familyViews.fillSwitch(model, params, byFamily);
        }
        if (familyList != null) {
            familyViews.fill(model, familyList);
        }
        // ADR-068: a listing opened from this list knows the list (its filter and page), so "back", "previous" and "next" are those of this list; "" while the page is off
        Map<String, String> opened = new java.util.HashMap<>(params);
        opened.put("nav", "1");
        scope.ifPresent(found -> opened.put("project", found.selected() == null ? "all" : found.selected().toString()));
        model.addAttribute("rowQuery", listingPage == null ? "" : ConsoleWorkspaceListingController.listQuery(opened));
        model.addAttribute("reexport", listings.needsReexport(actor.clientId(), items.stream().map(ListingSummary::id).toList()));
        model.addAttribute("page", page);
        model.addAttribute("sellerAccounts", sellerAccounts);
        if (review() != null) {
            // ADR-072: where every account here is reviewed, "ready to export" is no action of this list
            model.addAttribute("reviewEverywhere", review().allRequired(actor, sellerAccounts));
        }
        model.addAttribute("owners", emails);
        model.addAttribute("statuses", statuses);
        if (queue != null && familyList != null) {
            // the bulk fix of the chosen sets (ADR-073): for whoever may fix listings of one of these projects; each set is asked again when it is written
            model.addAttribute("queueFix", sellerAccounts.stream().map(a -> a.projectId()).filter(java.util.Objects::nonNull).distinct()
                    .anyMatch(id -> queue.mayFix(actor, id, true)));
        }
        model.addAttribute("filterAccount", filter.accountId() == null ? "" : filter.accountId().toString());
        model.addAttribute("filterMarketplace", filter.marketplace() == null ? "" : filter.marketplace().name());
        model.addAttribute("filterStatus", filter.status() == null ? "" : filter.status().name());
        model.addAttribute("filterOwner", owner);
        model.addAttribute("filterQuery", filter.query());
        scope.ifPresent(found -> ProjectViews.fill(model, found, "/console/workspace", messages));
        model.addAttribute("filtered", !filter.within(null).equals(ListingFilter.none()) && (filter.accountId() != null || filter.marketplace() != null
                || filter.status() != null || filter.owner() != null || filter.noOwner() || !filter.query().isEmpty()) || check != null);
        if (audit != null) {
            List<String[]> checks = new ArrayList<>();
            for (String code : checkCodes()) {
                checks.add(new String[] {code, messages.get("workspace.audit.state." + code.toLowerCase(java.util.Locale.ROOT))});
            }
            model.addAttribute("auditOn", true);
            model.addAttribute("checks", checks);
            model.addAttribute("filterCheck", check == null ? "" : check);
        }
        org.springframework.web.util.UriComponentsBuilder href = org.springframework.web.util.UriComponentsBuilder.fromPath("/console/workspace");
        String[][] kept = {{"account", filter.accountId() == null ? "" : filter.accountId().toString()},
                {"marketplace", filter.marketplace() == null ? "" : filter.marketplace().name()},
                {"status", filter.status() == null ? "" : filter.status().name()}, {"owner", owner},
                {"check", audit == null || check == null ? "" : check}, {"q", filter.query()}};
        for (String[] pair : kept) {
            if (!pair[1].isEmpty()) {
                href.queryParam(pair[0], pair[1]);
            }
        }
        model.addAttribute("prevHref", page.page() > 0 ? href.cloneBuilder().queryParam("page", page.page() - 1).build().encode().toUriString() : null);
        model.addAttribute("nextHref", page.page() + 1 < page.pages()
                ? href.cloneBuilder().queryParam("page", page.page() + 1).build().encode().toUriString() : null);
        model.addAttribute("admin", actor.admin());
        model.addAttribute("hasAccounts", !sellerAccounts.isEmpty());
        model.addAttribute("first", page.total() == 0 ? 0 : (long) page.page() * page.pageSize() + 1);
        model.addAttribute("last", Math.min(page.total(), (long) (page.page() + 1) * page.pageSize()));
        return "console/workspace";
    }

    // ------------------------------------------------------------------ detail

    @GetMapping("/listings/{id}")
    public String detail(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                         HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Listing listing = access.listing(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        SellerAccount account = accounts.find(actor.clientId(), listing.accountId()).orElseThrow();
        // ADR-069: an Amazon parent and an Amazon child are read and edited on the page of their family, at their row
        if (familyPage != null && account.marketplace() == Marketplace.AMAZON) {
            Optional<String> family = familyPage.addressOf(actor, listing, params);
            if (family.isPresent()) {
                return "redirect:" + family.get();
            }
        }
        // ADR-068: an Etsy listing and an Amazon listing without a parent are read and edited on one page; a parent and a child keep this one (until F-1)
        if (listingPage != null && listingPage.shows(listing, account)) {
            return listingPage.page(actor, listing, account, params, model, response);
        }
        Template template = templates.find(actor.clientId(), listing.templateId()).orElseThrow();
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<FieldRow> fields = new ArrayList<>();
        java.util.Set<String> shown = new java.util.HashSet<>();
        for (TemplateColumn column : template.columns()) {
            String value = listing.data().get(column.key());
            shown.add(column.key());
            if (value != null) {
                String target = targetOf(template, column.key());
                fields.add(new FieldRow(column.header().isBlank() ? column.key() : column.header(), value, target == null ? "" : labels.target(target),
                        target == null));
            }
        }
        listing.data().forEach((key, value) -> {
            if (!shown.contains(key)) {
                String target = template.kind() == TemplateKind.ETSY_FIELDS && key.contains("~") ? key.substring(0, key.indexOf('~')) : null;
                fields.add(new FieldRow(key, value, target == null ? "" : labels.target(target), target == null));
            }
        });
        List<HistoryRow> history = new ArrayList<>();
        listings.history(actor.clientId(), id).forEach(h -> history.add(new HistoryRow(h.version(), messages.get("workspace.change." + h.kind().name().toLowerCase(java.util.Locale.ROOT)),
                labels.status(h.status()), h.ownerAccountId() == null ? null : emails.get(h.ownerAccountId()),
                h.changedBy() == null ? null : emails.get(h.changedBy()), ConsoleDates.dateTime(messages, h.changedAt()))));
        model.addAttribute("listing", listing);
        model.addAttribute("account", account);
        model.addAttribute("marketplaceLabel", labels.marketplace(account.marketplace()));
        model.addAttribute("kindLabel", labels.kind(template.kind()));
        model.addAttribute("template", template);
        model.addAttribute("statusLabel", labels.status(listing.status()));
        model.addAttribute("roleLabel", labels.role(listing.role()));
        model.addAttribute("sourceLabel", messages.get("workspace.source." + listing.source().name().toLowerCase(java.util.Locale.ROOT)));
        model.addAttribute("ownerEmail", listing.ownerAccountId() == null ? null : emails.get(listing.ownerAccountId()));
        model.addAttribute("owners", emails);
        model.addAttribute("fields", fields);
        model.addAttribute("history", history);
        model.addAttribute("created", ConsoleDates.dateTime(messages, listing.createdAt()));
        model.addAttribute("updated", ConsoleDates.dateTime(messages, listing.updatedAt()));
        model.addAttribute("children", listing.sku() == null ? List.of() : listings.children(actor.clientId(), listing.accountId(), listing.sku()));
        model.addAttribute("parent", listing.parentSku() == null ? null : listings.existing(actor.clientId(), listing.accountId(), List.of(listing.parentSku())).get(listing.parentSku()));
        model.addAttribute("clonedFrom", listing.clonedFrom() == null ? null : access.listing(actor, listing.clonedFrom()).orElse(null));
        model.addAttribute("customization", listings.customization(actor.clientId(), listing.accountId(), listing.sku()).orElse(null));
        // ADR-066: with the projects on, "admin" is what the person may do in this listing's project (the responsible person, deleting); off: an ADMIN
        model.addAttribute("admin", access.canChangeOwner(actor, listing.accountId()));
        model.addAttribute("canEdit", access.canEdit(actor, listing.accountId(), listing.ownerAccountId()));
        if (access.projects() != null) {
            model.addAttribute("brandName", account.brand());
        }
        releaseViews.fill(model, actor, listing, account);
        WorkspaceAuditViews audit = auditViews == null ? null : auditViews.getIfAvailable();
        if (audit != null) {
            model.addAttribute("auditOn", true);
            model.addAttribute("audit", audit.detail(actor.clientId(), listing, account).orElse(null));
        }
        return "console/workspace-detail";
    }

    /** The states of the audit's filter, in the order the list offers them; {@code NONE} is a listing that was never audited. */
    private static final List<String> CHECKS = List.of("NEW_RISK", "ERROR", "WARNING", "CLEAN", "INCOMPLETE", "NONE");

    /** Whether the dashboards (ADR-074) are on: the list then also filters by "blocked", which their numbers link to. */
    private boolean boards;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setBoards(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader> reader) {
        this.boards = reader.getIfAvailable() != null;
    }

    private List<String> checkCodes() {
        if (!boards) {
            return CHECKS;
        }
        List<String> codes = new ArrayList<>(CHECKS);
        codes.add("BLOCKED");
        return codes;
    }

    /** A value of the {@code check} parameter the list knows, upper case, or null: an unknown word is no filter, never an error. */
    private String checkFilter(String value) {
        if (value == null) {
            return null;
        }
        String code = value.strip().toUpperCase(java.util.Locale.ROOT);
        return checkCodes().contains(code) ? code : null;
    }

    private static String targetOf(Template template, String key) {
        return template.mapping().targets().get(key);
    }

    @PostMapping("/listings/{id}/owner")
    public String changeOwner(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam(defaultValue = "") String owner,
                              @RequestParam long version, RedirectAttributes redirect) {
        Actor actor = actor(user);
        Listing target = access.listing(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!access.canChangeOwner(actor, target.accountId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        UUID ownerId = uuid(owner);
        if (ownerId != null && (!roles.emails(actor.clientId()).containsKey(ownerId) || !access.mayBeResponsible(actor, target.accountId(), ownerId))) {
            redirect.addFlashAttribute("error", new WorkspaceLabels(messages).error("owner.unknown"));
            return "redirect:/console/workspace/listings/" + id;
        }
        if (listings.changeOwner(actor.clientId(), id, ownerId, version, actor.accountId())) {
            redirect.addFlashAttribute("notice", messages.get("workspace.detail.owner.saved"));
        } else {
            redirect.addFlashAttribute("error", messages.get("workspace.detail.conflict"));
        }
        return "redirect:/console/workspace/listings/" + id;
    }

    @PostMapping("/listings/{id}/delete")
    public String delete(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam long version,
                         RedirectAttributes redirect) {
        Actor actor = actor(user);
        Listing target = access.listing(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!access.canChangeOwner(actor, target.accountId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (listings.softDelete(actor.clientId(), id, version, actor.accountId())) {
            redirect.addFlashAttribute("notice", messages.get("workspace.detail.deleted"));
            return "redirect:/console/workspace";
        }
        redirect.addFlashAttribute("error", messages.get("workspace.detail.conflict"));
        return "redirect:/console/workspace/listings/" + id;
    }

    // ------------------------------------------------------------------ accounts and templates

    @GetMapping("/accounts")
    public String accountsPage(@AuthenticationPrincipal ConsoleUser user, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        List<AccountRow> rows = new ArrayList<>();
        ProjectAccess rules = access.projects();
        boolean requirementsOn = requirements != null && requirements.getIfAvailable() != null;
        java.util.Set<UUID> withRequirements = new java.util.HashSet<>();
        for (SellerAccount account : access.accounts(actor)) {
            List<TemplateRow> versions = new ArrayList<>();
            Map<TemplateKind, Integer> newest = new LinkedHashMap<>();
            List<Template> all = templates.list(actor.clientId(), account.id());
            for (Template t : all) {
                newest.merge(t.kind(), t.version(), Math::max);
            }
            for (Template t : all) {
                if (requirementsOn && t.kind() == TemplateKind.AMAZON_BULK) {
                    withRequirements.add(t.id());
                }
                versions.add(new TemplateRow(t.id(), labels.kind(t.kind()), t.version(), t.sourceFormat(), t.sourceFileName(),
                        t.fileSha256() == null ? null : t.fileSha256().substring(0, 12), ConsoleDates.dateTime(messages, t.createdAt()),
                        t.hasFile(), t.columns().size(), t.version() == newest.get(t.kind())));
            }
            boolean etsy = account.marketplace() == Marketplace.ETSY;
            rows.add(rules == null
                    ? new AccountRow(account, labels.marketplace(account.marketplace()), labels.format(account.exportFormat().name()), listings.count(actor.clientId(), account.id()),
                            versions, etsy)
                    : new AccountRow(account, labels.marketplace(account.marketplace()), labels.format(account.exportFormat().name()), listings.count(actor.clientId(), account.id()),
                            versions, etsy, access.canManage(actor, account.id()), projectNameOf(actor, account), account.brand()));
        }
        model.addAttribute("rows", rows);
        if (requirementsOn) {
            model.addAttribute("requirementTemplates", withRequirements);
        }
        model.addAttribute("admin", access.canManageSomewhere(actor));
        access.scope(actor, null).ifPresent(found -> {
            ProjectViews.fill(model, found, "/console/workspace/accounts", messages);
            List<Choice> places = new ArrayList<>();
            List<BrandGroup> groups = new ArrayList<>();
            for (var project : found.projects()) {
                if (project.enabled() && rules.can(actor, Operation.MANAGE_ACCOUNTS, project.id(), null)) {
                    places.add(new Choice(project.id().toString(), project.name()));
                    List<Choice> brands = new ArrayList<>();
                    projects.brands(actor, project.id()).stream().filter(b -> b.enabled())
                            .forEach(b -> brands.add(new Choice(b.id().toString(), b.name() + " (" + b.code() + ")")));
                    groups.add(new BrandGroup(project.id().toString(), project.name(), brands, projects.brands(actor, project.id()).stream().filter(b -> b.enabled()).map(b -> b.name()).toList()));
                }
            }
            model.addAttribute("accountProjects", places);
            model.addAttribute("brandGroups", groups);

            model.addAttribute("unbranded", found.projects().stream().mapToLong(p -> projects.accountsWithoutBrand(actor, p.id()).size()).sum());
        });
        model.addAttribute("marketplaces", List.of(new String[] {"AMAZON", labels.marketplace(Marketplace.AMAZON)},
                new String[] {"ETSY", labels.marketplace(Marketplace.ETSY)}));
        model.addAttribute("formats", List.of(new String[] {"XLSM", labels.format("XLSM")}, new String[] {"TXT", labels.format("TXT")}));
        return "console/workspace-accounts";
    }

    @PostMapping("/accounts")
    public String createAccount(@AuthenticationPrincipal ConsoleUser user, @RequestParam String name, @RequestParam String marketplace,
                                @RequestParam(defaultValue = "") String brand, @RequestParam(defaultValue = "XLSM") String exportFormat,
                                @RequestParam(defaultValue = "") String project, @RequestParam(defaultValue = "") String brandId,
                                RedirectAttributes redirect) {
        Actor actor = projects == null ? admin(user) : actor(user);
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        try {
            Marketplace m = WorkspaceTypes.parse(Marketplace.class, marketplace).orElseThrow(() -> new WorkspaceException("marketplace.unknown"));
            ExportFormat format = WorkspaceTypes.parse(ExportFormat.class, exportFormat).orElse(ExportFormat.XLSM);
            SellerAccount created;
            if (projects == null) {
                created = accounts.create(actor.clientId(), m, name, brand, format);
            } else {
                UUID projectId = uuid(project);
                if (projectId == null || access.projects().visibleProjects(actor).stream().noneMatch(p -> p.id().equals(projectId))) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                }
                created = projects.createAccount(actor, m, name, format, projectId, uuid(brandId));
            }
            if (m == Marketplace.ETSY) {
                templateService.ensureEtsy(actor.clientId(), created.id());
            }
            redirect.addFlashAttribute("notice", messages.get("workspace.accounts.created"));
        } catch (WorkspaceException e) {
            redirect.addFlashAttribute("error", labels.error(e.code()));
        } catch (ProjectException e) {
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
        }
        return "redirect:/console/workspace/accounts";
    }

    @PostMapping("/accounts/{id}")
    public String updateAccount(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam String name,
                                @RequestParam(defaultValue = "") String brand, @RequestParam(defaultValue = "XLSM") String exportFormat,
                                @RequestParam(defaultValue = "") String enabled, @RequestParam(defaultValue = "") String project,
                                @RequestParam(defaultValue = "") String brandId, @RequestParam(required = false) String brandName,
                                RedirectAttributes redirect) {
        Actor actor = projects == null ? admin(user) : actor(user);
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        try {
            ExportFormat format = WorkspaceTypes.parse(ExportFormat.class, exportFormat).orElse(ExportFormat.XLSM);
            SellerAccount current = access.account(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            if (projects != null) {
                if (!access.canManage(actor, id)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN);
                }
                // the free-text brand follows the brand row (ADR-066): the form has no such field
                brand = current.brand() == null ? "" : current.brand();
            }
            if (!accounts.update(actor.clientId(), id, name, brand, format, "on".equals(enabled) || "true".equals(enabled))) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            if (projects != null && (!project.isBlank() || !brandId.isBlank() || brandName != null)) {
                if (uuid(brandId) == null && brandName != null) {
                    // the field of the form is a name (or a short code) typed or picked from the one list of the project, not a select for each account
                    projects.assignAccountByBrandName(actor, id, uuid(project), brandName);
                } else {
                    projects.assignAccount(actor, id, uuid(project), uuid(brandId));
                }
            }
            redirect.addFlashAttribute("notice", messages.get("workspace.accounts.saved"));
        } catch (WorkspaceException e) {
            redirect.addFlashAttribute("error", labels.error(e.code()));
        } catch (ProjectException e) {
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
        }
        return "redirect:/console/workspace/accounts";
    }

    /** The original file of a template, byte for byte (an ADMIN's download: it may hold the seller's own data). */
    @GetMapping("/templates/{id}/file")
    public ResponseEntity<byte[]> templateFile(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id) {
        Actor actor = actor(user);
        Template template = templates.find(actor.clientId(), id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!access.canManage(actor, template.accountId())) {
            throw new ResponseStatusException(access.account(actor, template.accountId()).isPresent() ? HttpStatus.FORBIDDEN : HttpStatus.NOT_FOUND);
        }
        byte[] bytes = templates.fileBytes(actor.clientId(), id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String extension = "XLSM".equals(template.sourceFormat()) ? "xlsm" : "xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("template-v" + template.version() + "." + extension, StandardCharsets.UTF_8).build().toString())
                .body(bytes);
    }
}
