package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleFeedbackSupport;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.editor.EditorLimits;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.ConflictRow;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.FieldView;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.GroupView;
import com.thanhdatpb.listingguard.api.workspace.ListingComparison;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingHistory;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.HistorySnapshot;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.LiveStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.page.DraftCheckLimiter;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.page.ListingPageEnabled;
import com.thanhdatpb.listingguard.api.workspace.page.ListingPageProperties;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The unified page of a listing (ADR-068): reading and editing in one place, for an Etsy listing and an Amazon listing that has no parent. The two GET
 * routes it answers ({@code /listings/{id}}, and {@code /listings/{id}/edit} by a redirect) belong to the controllers that had them: they hand over here
 * while {@link #eligible} says so, and are what they were otherwise. Saving goes through {@link ListingEditor} (the lock of the account, the version, the
 * history, the event), the test of unsaved text through {@link DraftChecker} (nothing written), and what each person may do through {@link WorkspaceAccess}.
 * Every page is {@code no-store}: it shows listing text; every value is printed with {@code th:text}.
 */
@Controller
@RequestMapping("/console/workspace")
@ListingPageEnabled
public class ConsoleWorkspaceListingController {

    /** The parameters of the list a person came from; the page keeps them on every link so that "previous", "next" and "back" are those of that list. */
    static final List<String> LIST_PARAMS = List.of("account", "marketplace", "status", "owner", "check", "q", "project", "page");

    /** The block "Options" of an Etsy listing: the name of the column and what is in it, one value each. */
    public record OptionView(String label, List<String> values, String raw) {
    }

    /** The gate as the page shows it: why a listing may not go to "ready to export", in words. */
    public record GateView(boolean active, boolean auditOff, boolean mayGo, boolean opened, List<String> blocks, String openedReason, String state) {
    }

    /** A tab of the page: each tab is a page of its own, so a link. */
    public record Tab(String label, String href, Long count) {
    }

    /** One row of the difference viewer (the component's own shape). */
    public record DiffRow(String label, String before, String after, boolean changed) {
    }

    /** A link to a listing next to this one in the list, with its SKU. */
    public record NavLink(String href, String sku, String title) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final ListingEditor editor;
    private final ListingHistory history;
    private final ListingComparison comparison;
    private final ListingStatusService statusService;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final EditorViews views;
    private final WorkspaceReleaseViews releaseViews;
    private final ConsoleFeedbackSupport feedbackSupport;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ObjectProvider<AuditStore> auditStore;
    private final ObjectProvider<WorkspaceFindingFeedback> findingFeedback;
    private final ObjectProvider<DraftChecker> draftChecker;
    /** The requirements of the templates (ADR-071); absent while they are off, and then the page is what it was. */
    private ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> requirements;

    @org.springframework.beans.factory.annotation.Autowired
    void setRequirements(ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> requirements) {
        this.requirements = requirements;
    }
    private final ListingPageProperties properties;
    private final Pattern optionPattern;
    private final Clock clock;

    public ConsoleWorkspaceListingController(WorkspaceAccess access, WorkspaceTemplates templates, WorkspaceListings listings, ListingEditor editor,
                                             ListingHistory history, ListingComparison comparison, ListingStatusService statusService,
                                             ConsoleAccountRoles roles, ConsoleMessages messages, EditorViews views, WorkspaceReleaseViews releaseViews,
                                             ConsoleFeedbackSupport feedbackSupport, ObjectProvider<WorkspaceAuditViews> auditViews,
                                             ObjectProvider<AuditStore> auditStore, ObjectProvider<WorkspaceFindingFeedback> findingFeedback,
                                             ObjectProvider<DraftChecker> draftChecker, ListingPageProperties properties, Clock clock) {
        this.access = access;
        this.templates = templates;
        this.listings = listings;
        this.editor = editor;
        this.history = history;
        this.comparison = comparison;
        this.statusService = statusService;
        this.roles = roles;
        this.messages = messages;
        this.views = views;
        this.releaseViews = releaseViews;
        this.feedbackSupport = feedbackSupport;
        this.auditViews = auditViews;
        this.auditStore = auditStore;
        this.findingFeedback = findingFeedback;
        this.draftChecker = draftChecker;
        this.properties = properties;
        this.optionPattern = Pattern.compile(properties.optionHeaderPattern());
        this.clock = clock;
    }

    // ------------------------------------------------------------------ which listings

    /**
     * Whether a listing is shown on this page: an Etsy listing, and an Amazon listing with no parent (it is neither a parent nor a child). An Amazon parent
     * or child keeps the pages it had until F-1 puts the whole set on one page (ADR-068 §2). The one place that decides it.
     */
    public static boolean eligible(Listing listing, SellerAccount account) {
        return account.marketplace() == Marketplace.ETSY || listing.role() == ListingRole.STANDALONE;
    }

    /** The Amazon product families (ADR-069); a listing that is in one has the page of its family, so it is not shown here. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.FamilyHooks> familyHooks;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setFamilyHooks(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.FamilyHooks> hooks) {
        this.familyHooks = hooks;
    }

    /**
     * Whether this page shows a listing (ADR-068 §2, changed by ADR-069): {@link #eligible}, and with the families on also an Amazon listing that is a parent without
     * children or a child-less row of any role, since a family of one has no grid. A member of a family is never shown here: its page is the page of its family.
     */
    public boolean shows(Listing listing, SellerAccount account) {
        if (eligible(listing, account)) {
            return true;
        }
        var hooks = familyHooks == null ? null : familyHooks.getIfAvailable();
        return hooks != null && account.marketplace() == Marketplace.AMAZON && !hooks.memberOf(listing);
    }

    /** Where "previous" and "next" lead: with the Workbench on, there (ADR-081 §2.1). */
    private ListingLinks links;

    @org.springframework.beans.factory.annotation.Autowired
    void setListingLinks(ListingLinks links) {
        this.links = links;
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

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    /** The query of the list the person came from, as {@code ?a=b&c=d} or the empty string; {@code nav=1} marks a page opened from a list. */
    static String listQuery(Map<String, String> params) {
        UriComponentsBuilder builder = UriComponentsBuilder.newInstance();
        boolean any = false;
        for (String name : LIST_PARAMS) {
            String value = params.get(name);
            if (value != null && !value.isBlank()) {
                builder.queryParam(name, value.strip());
                any = true;
            }
        }
        if (any || "1".equals(params.get("nav"))) {
            builder.queryParam("nav", "1");
            return builder.build().encode().toUriString();
        }
        return "";
    }

    /**
     * The filter of the list the person came from. The projects are read from the address, never from the person's remembered choice: the list puts the project it
     * showed on every link ({@code project=<id>} or {@code all}), so this reads no statement of its own, and a project the person does not see is a 404.
     */
    private ListingFilter filterOf(Actor actor, Map<String, String> params) {
        String owner = params.getOrDefault("owner", "");
        UUID ownerId = "me".equals(owner) ? actor.accountId() : uuid(owner);
        Set<UUID> within = null;
        var rules = access.projects();
        if (rules != null) {
            Set<UUID> visible = new java.util.LinkedHashSet<>();
            rules.visibleProjects(actor).forEach(project -> visible.add(project.id()));
            String asked = params.get("project");
            if (asked == null || asked.isBlank() || "all".equalsIgnoreCase(asked.strip())) {
                within = visible;
            } else {
                UUID id = uuid(asked);
                if (id == null || !visible.contains(id)) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                }
                within = Set.of(id);
            }
        }
        return new ListingFilter(uuid(params.get("account")), WorkspaceTypes.parse(Marketplace.class, params.get("marketplace")).orElse(null),
                WorkspaceTypes.parse(ListingStatus.class, params.get("status")).orElse(null), ownerId, "none".equals(owner),
                params.getOrDefault("q", "").strip()).within(within);
    }

    // ------------------------------------------------------------------ the page

    /** The page of a listing the caller has found and found {@link #eligible}. */
    public String page(Actor actor, Listing listing, SellerAccount account, Map<String, String> params, Model model, HttpServletResponse response) {
        noStore(response);
        fill(model, actor, listing, account, Map.of(), null, null, null, params);
        return "console/workspace-listing";
    }

    /** What the page needs. {@code typed} are values the person typed that the inputs show instead of the stored ones; {@code draft} is the test of them. */
    private void fill(Model model, Actor actor, Listing listing, SellerAccount account, Map<String, String> typed, String error, List<ConflictRow> conflict,
                      DraftChecker.Item draft, Map<String, String> params) {
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        // the newest template of the account is read first: when it is the listing's own (nearly always) it is the one read and the answer to "is there a newer one"
        Optional<Template> newest = templates.current(actor.clientId(), listing.accountId(),
                account.marketplace() == Marketplace.ETSY ? TemplateKind.ETSY_FIELDS : TemplateKind.AMAZON_BULK);
        boolean ownTemplate = newest.isPresent() && newest.get().id().equals(listing.templateId());
        Template template = ownTemplate ? newest.get() : templates.find(actor.clientId(), listing.templateId()).orElseThrow();
        boolean newerTemplate = !ownTemplate && newest.isPresent() && newest.get().version() > template.version();
        Map<UUID, String> emails = roles.emails(actor.clientId());
        // FLAT-1: who changed the listing last and when, from its history (one statement)
        model.addAttribute("lastChange", labels.lastChange(listings.lastChange(actor.clientId(), java.util.List.of(listing.id())), emails));
        boolean canEdit = access.canEdit(actor, listing.accountId(), listing.ownerAccountId());
        ListingComparison.Comparison compared = access.projects() != null && listing.clonedFrom() != null && access.listing(actor, listing.clonedFrom()).isEmpty() ? null
                : comparison.of(actor.clientId(), listing, template, account).orElse(null);
        ListingEditor.Layout layout = editor.layout(template, account, listing.data(), false);
        EditorLimits limits = views.limits(account, listing);
        // ADR-071: what the template's requirements say about its columns (which are required, which offer a list); null while they are off
        TemplateHints hints = TemplateHints.of(requirements == null ? null : requirements.getIfAvailable(), actor.clientId(), template, messages);
        List<GroupView> groups = views.groups(layout, typed, compared, limits, labels, account, canEdit, hints);
        List<FieldView> passthrough = views.fieldViews("p", layout.passthrough(), typed, compared, null, canEdit, 0, hints);
        if (hints != null) {
            model.addAttribute("hasLists", Stream.concat(groups.stream().flatMap(g -> g.fields().stream()), passthrough.stream()).anyMatch(f -> f.listId() != null));
            model.addAttribute("passthroughOpen", passthrough.stream().anyMatch(f -> f.required() && (f.value() == null || f.value().isBlank())));
        }

        // the audit, the project's profile and the gate are each read once for the page (ADR-068 §8)
        WorkspaceAuditViews audit = auditViews.getIfAvailable();
        AuditStore store = auditStore.getIfAvailable();
        RuleProfiles.View profile = audit == null ? null : audit.profileOf(actor.clientId(), account);
        AuditStore.AuditAndFindings read = store == null ? null : store.auditAndFindings(actor.clientId(), listing.id()).orElse(null);
        StoredAudit stored = read == null ? null : read.audit();
        List<StoredFinding> storedFindings = read == null ? List.of() : read.findings();
        ListingStatusService.Verdict verdict = statusService.verdictOf(actor.clientId(), listing, stored, read == null ? null : storedFindings,
                profile == null ? null : profile.version(), profile != null);
        FindingsPanel panel = null;
        if (audit != null) {
            java.util.function.Function<String, FindingsPanel.Binding> bindings = bindings(groups, passthrough, template);
            if (draft != null && draft.valid()) {
                List<StoredFinding> found = new ArrayList<>();
                for (int i = 0; i < draft.findings().size(); i++) {
                    found.add(WorkspaceAuditViews.stored(i, draft.findings().get(i)));
                }
                panel = audit.panel(listing, account, null, found, bindings, profile, true, false, ConsoleDates.dateTime(messages, clock.instant()),
                        audit.state(draft.state()), draft.trademarkRan());
            } else if (stored != null) {
                List<StoredFinding> found = storedFindings;
                boolean current = stored.inputHash().equals(statusService.inputHash(actor.clientId(), listing));
                panel = audit.panel(listing, account, stored.inputHash(), found, bindings, profile, false, !current,
                        ConsoleDates.dateTime(messages, stored.auditedAt()), audit.state(stored.state()), stored.trademarkRan());
            }
            WorkspaceFindingFeedback feedback = findingFeedback.getIfAvailable();
            if (panel != null && !panel.draft() && feedback != null && !panel.stale()) {
                List<StoredFinding> found = storedFindings;
                feedbackSupport.populateWorkspace(model, actor.accountId(), feedback.mine(actor.clientId(), actor.accountId(), listing.id(), stored.inputHash(), found));
            } else {
                feedbackSupport.populateWorkspace(model, actor.accountId(), null);
            }
        }
        model.addAttribute("panel", panel);
        model.addAttribute("auditOn", audit != null);
        model.addAttribute("auditState", audit == null ? null : stored == null ? audit.none() : audit.state(stored.state()));
        model.addAttribute("fieldFindings", fieldFindings(panel));
        model.addAttribute("draftChecked", draft != null);
        model.addAttribute("draftError", draft != null && !draft.valid() ? labels.error(draft.errorCode()) : null);

        ListingStatusService.Verdict gate = verdict;
        model.addAttribute("gate", new GateView(statusService.gateActive(), !statusService.auditActive(), gate.mayGo(), gate.opened() != null && !gate.blocks().isEmpty(),
                gate.blocks().stream().map(labels::block).toList(), gate.opened() == null ? null : gate.opened().reason(), gate.state()));

        model.addAttribute("creating", false);
        model.addAttribute("listing", listing);
        model.addAttribute("account", account);
        model.addAttribute("marketplaceLabel", labels.marketplace(account.marketplace()));
        model.addAttribute("statusCode", listing.status().name().toLowerCase(java.util.Locale.ROOT));
        model.addAttribute("statusLabel", labels.status(listing.status()));
        model.addAttribute("ownerEmail", listing.ownerAccountId() == null ? null : emails.get(listing.ownerAccountId()));
        model.addAttribute("projectName", projectName(actor, account));
        model.addAttribute("brandName", account.brand());
        model.addAttribute("groups", groups);
        model.addAttribute("passthrough", passthrough);
        model.addAttribute("canEdit", canEdit);
        Map<LiveStatus, String> liveStatusLabels = new java.util.EnumMap<>(LiveStatus.class);
        for (LiveStatus value : LiveStatus.values()) {
            liveStatusLabels.put(value, messages.get("workspace.marketplace.state." + value.name().toLowerCase(java.util.Locale.ROOT)));
        }
        model.addAttribute("liveStatusLabels", liveStatusLabels);
        model.addAttribute("liveStatusLabel", liveStatusLabels.get(listing.marketplaceState().liveStatus()));
        model.addAttribute("canClone", access.can(actor, Operation.IMPORT, listing.accountId(), null));
        model.addAttribute("admin", access.canOpenGate(actor, listing.accountId()));
        model.addAttribute("error", error != null ? error : model.getAttribute("error"));
        model.addAttribute("conflict", conflict);
        model.addAttribute("conflictTheirs", conflict == null ? List.<DiffRow>of() : conflict.stream().filter(ConflictRow::theirsChanged)
                .map(row -> new DiffRow(row.header(), row.base(), row.theirs(), true)).toList());
        model.addAttribute("conflictMine", conflict == null ? List.<DiffRow>of() : conflict.stream().filter(ConflictRow::yoursChanged)
                .map(row -> new DiffRow(row.header(), row.base(), row.yours(), true)).toList());
        model.addAttribute("customization", listing.sku() == null || account.marketplace() != Marketplace.AMAZON ? null
                : listings.customization(actor.clientId(), listing.accountId(), listing.sku()).orElse(null));
        model.addAttribute("compared", compared);
        model.addAttribute("comparedFrom", compared == null ? null : compared.original());
        model.addAttribute("sameTitleOthers", compared == null ? List.of() : compared.sameAccount());
        model.addAttribute("newerTemplate", newerTemplate);
        model.addAttribute("limitsKnown", limits != null);
        model.addAttribute("canCheck", canEdit && draftChecker.getIfAvailable() != null && audit != null);
        releaseViews.fill(model, actor, listing, account, gate);
        ReviewConsole reviewViews = review();
        if (reviewViews != null && reviewViews.required(actor, account.id())) {
            Map<String, String> headers = new java.util.HashMap<>();
            Map<String, String> inputs = new java.util.HashMap<>();
            Stream.concat(groups.stream().flatMap(g -> g.fields().stream()), passthrough.stream()).forEach(f -> {
                headers.put(f.key(), f.header());
                inputs.put(f.key(), f.id());
            });
            var unit = new com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Unit(listing.accountId(), listing.sku(), listing, List.of(listing));
            model.addAttribute("rv", reviewViews.panel(actor, unit, reviewViews.read(actor, List.of(listing)), emails,
                    (row, column) -> headers.getOrDefault(column, column), (row, column) -> column == null ? "listing-form" : inputs.getOrDefault(column, "listing-form")));
        }
        model.addAttribute("isAmazon", account.marketplace() == Marketplace.AMAZON);
        model.addAttribute("options", options(listing, account));
        model.addAttribute("exportHref", "/console/workspace/export?account=" + account.id() + "&status=" + listing.status().name() + "&q="
                + java.net.URLEncoder.encode(listing.sku(), java.nio.charset.StandardCharsets.UTF_8));
        model.addAttribute("fieldIds", groups.stream().flatMap(g -> g.fields().stream()).map(FieldView::id).toList());

        // the list the person came from: the way back, and the listing before and after in its order (one statement)
        String query = listQuery(params);
        model.addAttribute("listQuery", query);
        String back = "/console/workspace" + query.replace("&nav=1", "").replace("?nav=1", "");
        model.addAttribute("backHref", back);
        model.addAttribute("trail", List.of(new String[] {messages.get("workspace.detail.back"), back}, new String[] {listing.sku(), null}));
        String here = "/console/workspace/listings/" + listing.id() + query;
        model.addAttribute("pageTabs", List.of(new Tab(messages.get("workspace.page.tab.content"), here, null),
                new Tab(messages.get("workspace.page.tab.history"), "/console/workspace/listings/" + listing.id() + "/history", null)));
        NavLink previous = null;
        NavLink next = null;
        if ("1".equals(params.get("nav"))) {
            WorkspaceListings.Neighbors neighbors = listings.neighbors(actor.clientId(), filterOf(actor, params), checkOf(params), listing, account);
            previous = link(neighbors.previous(), query);
            next = link(neighbors.next(), query);
        }
        model.addAttribute("previous", previous);
        model.addAttribute("next", next);
    }

    private static String checkOf(Map<String, String> params) {
        String check = params.get("check");
        return check == null || check.isBlank() ? null : check.strip().toUpperCase(java.util.Locale.ROOT);
    }

    private NavLink link(WorkspaceListings.Neighbor neighbor, String query) {
        return neighbor == null ? null : new NavLink(links.open(neighbor.id()) + query, neighbor.sku(), neighbor.title());
    }

    private String projectName(Actor actor, SellerAccount account) {
        var rules = access.projects();
        if (rules == null || account.projectId() == null) {
            return null;
        }
        return rules.visibleProjects(actor).stream().filter(p -> p.id().equals(account.projectId())).map(p -> p.name()).findFirst().orElse(null);
    }

    /** Where the input of a field is: {@code title} to the input of the title; {@code bullet_points[1]} to the second input of the bullets that has text. */
    private static java.util.function.Function<String, FindingsPanel.Binding> bindings(List<GroupView> groups, List<FieldView> passthrough, Template template) {
        Map<String, GroupView> byTarget = new LinkedHashMap<>();
        groups.forEach(g -> byTarget.putIfAbsent(g.target(), g));
        return path -> {
            if (path.startsWith("col:")) {
                // ADR-071: a finding of the template's requirements in a column that has no standard field is the input of that column
                try {
                    int index = Integer.parseInt(path.substring(4));
                    String key = template.columns().stream().filter(c -> c.index() == index).map(c -> c.key()).findFirst().orElse(null);
                    return Stream.concat(groups.stream().flatMap(g -> g.fields().stream()), passthrough.stream()).filter(f -> f.key().equals(key)).findFirst()
                            .map(f -> new FindingsPanel.Binding(f.id(), false)).orElse(null);
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            int bracket = path.indexOf('[');
            String base = bracket < 0 ? path : path.substring(0, bracket);
            GroupView group = byTarget.get(base);
            if (group == null || group.fields().isEmpty()) {
                return null;
            }
            if (bracket < 0) {
                return new FindingsPanel.Binding(group.fields().get(0).id(), false);
            }
            int index;
            try {
                index = Integer.parseInt(path.substring(bracket + 1, path.length() - 1));
            } catch (NumberFormatException e) {
                return null;
            }
            // a list inside one input (Etsy's tags, comma-separated): a place in the list is not a place in the input
            if (group.fields().size() == 1) {
                return new FindingsPanel.Binding(group.fields().get(0).id(), true);
            }
            List<FieldView> filled = group.fields().stream().filter(f -> f.value() != null && !f.value().isBlank()).toList();
            return index < filled.size() ? new FindingsPanel.Binding(filled.get(index).id(), false) : null;
        };
    }

    /** The findings under each input: input id to the entries that point at it, for the line under the field. */
    private static Map<String, List<FindingsPanel.Entry>> fieldFindings(FindingsPanel panel) {
        Map<String, List<FindingsPanel.Entry>> map = new LinkedHashMap<>();
        if (panel != null) {
            panel.groups().stream().filter(FindingsPanel.Group::bound)
                    .forEach(g -> map.computeIfAbsent(g.inputId(), id -> new ArrayList<>()).addAll(g.entries()));
        }
        return map;
    }

    /** The columns of an Etsy listing outside the fixed fields whose header the configured pattern calls an option (size, colour, design); empty for none. */
    private List<OptionView> options(Listing listing, SellerAccount account) {
        List<OptionView> options = new ArrayList<>();
        if (account.marketplace() != Marketplace.ETSY) {
            return options;
        }
        listing.data().forEach((key, value) -> {
            if (key.startsWith("extra:") && value != null && !value.isBlank()) {
                String header = key.substring("extra:".length());
                if (optionPattern.matcher(header).matches()) {
                    List<String> values = new ArrayList<>();
                    for (String part : value.split("[;\\n|]+")) {
                        if (!part.isBlank()) {
                            values.add(part.strip());
                        }
                    }
                    options.add(new OptionView(header, values, value));
                }
            }
        });
        return options;
    }

    // ------------------------------------------------------------------ save

    @PostMapping("/listings/{id}")
    public String save(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                       RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Listing listing = access.listing(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        SellerAccount account = access.account(actor, listing.accountId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!shows(listing, account)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Map<String, String> typed = DraftChecker.posted(params);
        long version = version(params);
        try {
            ListingEditor.Saved saved = editor.save(actor, id, version, typed);
            boolean released = saved.listing().status() == ListingStatus.EXPORTED || saved.listing().status() == ListingStatus.LIVE;
            redirect.addFlashAttribute("notice", saved.changed() ? messages.get(saved.readyReverted() ? "workspace.edit.saved.draft"
                    : released ? "workspace.edit.saved.reexport" : "workspace.edit.saved") : messages.get("workspace.edit.unchanged"));
            return "redirect:/console/workspace/listings/" + id + listQuery(params);
        } catch (ListingEditor.VersionConflict conflict) {
            response.setStatus(HttpStatus.CONFLICT.value());
            fill(model, actor, conflict.current(), account, typed, null, conflictRows(actor, conflict.current(), account, version, typed), null, params);
            return "console/workspace-listing";
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            fill(model, actor, listing, account, typed, new WorkspaceLabels(messages).error(e.code()), null, null, params);
            return "console/workspace-listing";
        }
    }

    @PostMapping("/listings/{id}/marketplace-state")
    public String saveMarketplaceState(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id,
                                       @RequestParam Map<String, String> params, RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Listing listing = access.listing(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        SellerAccount account = access.account(actor, listing.accountId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!shows(listing, account)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!access.canEdit(actor, listing.accountId(), listing.ownerAccountId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (!params.keySet().containsAll(Set.of("marketplaceItemId", "storeAccountName", "liveStatus"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String value = params.get("liveStatus");
        LiveStatus liveStatus;
        try {
            liveStatus = value.isEmpty() ? null : LiveStatus.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            editor.saveMarketplaceState(actor, id, version(params), params.get("marketplaceItemId"), params.get("storeAccountName"), liveStatus);
        } catch (ListingEditor.VersionConflict e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        } catch (WorkspaceException e) {
            throw new ResponseStatusException(switch (e.code()) {
                case "forbidden" -> HttpStatus.FORBIDDEN;
                case WorkspaceException.UNKNOWN_LISTING -> HttpStatus.NOT_FOUND;
                default -> HttpStatus.UNPROCESSABLE_ENTITY;
            });
        }
        redirect.addFlashAttribute("notice", messages.get("workspace.marketplace.saved"));
        return "redirect:/console/workspace/listings/" + id + listQuery(params);
    }

    private static long version(Map<String, String> params) {
        try {
            return Long.parseLong(params.getOrDefault("version", "").strip());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    private List<ConflictRow> conflictRows(Actor actor, Listing current, SellerAccount account, long base, Map<String, String> typed) {
        Template template = templates.find(actor.clientId(), current.templateId()).orElseThrow();
        Map<String, String> was = history.snapshot(actor.clientId(), current.id(), base).map(HistorySnapshot::data).orElse(null);
        List<ConflictRow> rows = new ArrayList<>();
        for (ListingEditor.Field field : editor.layout(template, account, current.data(), false).all()) {
            if (field.readOnly()) {
                continue;
            }
            String theirs = current.data().getOrDefault(field.key(), "");
            String yours = typed.containsKey(field.key()) ? typed.get(field.key()).replace("\r\n", "\n") : theirs;
            String before = was == null ? null : was.getOrDefault(field.key(), "");
            boolean theirsChanged = before != null && !before.equals(theirs);
            boolean yoursChanged = before == null ? !yours.equals(theirs) : !yours.equals(before);
            if (theirsChanged || yoursChanged) {
                rows.add(new ConflictRow(field.header().isBlank() ? field.key() : field.header(), before, yours, theirs, yoursChanged, theirsChanged));
            }
        }
        return rows;
    }

    // ------------------------------------------------------------------ the test of unsaved text

    /**
     * "Test": what the checks say of the text in the form, which nothing has saved (ADR-068 §4a). Writes nothing. With htmx (header {@code HX-Request}) the
     * answer is the panel of findings alone; without a script it is the page again with the text that was typed. Too many tests is a 429.
     */
    @PostMapping("/listings/{id}/check")
    public String check(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                        @RequestHeader(name = "HX-Request", required = false) String htmx, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        DraftChecker checker = draftChecker.getIfAvailable();
        Listing listing = access.listing(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        SellerAccount account = access.account(actor, listing.accountId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (checker == null || !shows(listing, account)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!access.canEdit(actor, listing.accountId(), listing.ownerAccountId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Map<String, String> typed = DraftChecker.posted(params);
        boolean fragment = "true".equalsIgnoreCase(htmx);
        DraftChecker.Item item = null;
        String limited = null;
        try {
            item = checker.check(actor, List.of(new DraftChecker.Draft(id, typed))).items().get(0);
        } catch (DraftCheckLimiter.Limited e) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()));
            limited = messages.get("workspace.page.check.limited", e.retryAfterSeconds());
        }
        fill(model, actor, listing, account, typed, limited, null, item, params);
        model.addAttribute("limited", limited != null);
        return fragment ? "console/workspace-listing :: draftResult" : "console/workspace-listing";
    }

    /** Where the old edit address goes (ADR-068 §2): the page, with the query it had; the notice of the redirect that brought the person is kept. */
    public String redirectFrom(UUID id, HttpServletRequest request, RedirectAttributes redirect) {
        var flash = org.springframework.web.servlet.support.RequestContextUtils.getInputFlashMap(request);
        if (flash != null) {
            flash.forEach((name, value) -> redirect.addFlashAttribute(String.valueOf(name), value));
        }
        String query = request.getQueryString();
        return "redirect:/console/workspace/listings/" + id + (query == null || query.isBlank() ? "" : "?" + query);
    }
}
