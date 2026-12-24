package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Page;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingAttention.Cause;
import com.thanhdatpb.listingguard.api.app.listings.ListingAttention.Item;
import com.thanhdatpb.listingguard.api.app.listings.ListingAttention.SetAttention;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexStore.Counts;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexStore.PageOf;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexStore.Scope;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Account;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Action;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Bulk;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.CauseRow;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Empty;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Filters;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Group;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Header;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Issue;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.StripLink;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Links;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Option;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Row;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Strip;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.StatusTab;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.WorkspaceFamilies;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Member;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import com.thanhdatpb.listingguard.api.workspace.audit.WorkspaceAudit;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * The list of listings, the landing page of a seller (ADR-085, ADR-083 plan C): the questions the screen asks, answered as one view model. Who sees what is
 * decided here from the viewer's roles and {@link WorkspaceAccess}, never by the screen. What needs attention is read from the work queue
 * ({@link ListingAttention}) in three statements; the page, the counts and the header are one statement each, so the whole answer stays within the budget of
 * a request of {@code /app-api}.
 */
@Service
@AppNavEnabled
public class ListingIndexScreen {

    /** The statuses of the sets under each tab; {@code ATTENTION} and {@code ALL} hold every status. */
    private static final Map<String, Set<ListingStatus>> TABS = new LinkedHashMap<>();

    static {
        TABS.put("ATTENTION", EnumSet.noneOf(ListingStatus.class));
        TABS.put("DRAFT", EnumSet.of(ListingStatus.DRAFT, ListingStatus.CHANGES_REQUESTED));
        TABS.put("REVIEW", EnumSet.of(ListingStatus.IN_REVIEW));
        TABS.put("READY", EnumSet.of(ListingStatus.READY_TO_EXPORT, ListingStatus.APPROVED));
        TABS.put("LIVE", EnumSet.of(ListingStatus.EXPORTED, ListingStatus.LIVE));
        TABS.put("ALL", EnumSet.noneOf(ListingStatus.class));
    }

    private static final int SHEET_MAX = 5000;
    private static final Duration DATE_TTL = Duration.ofMinutes(10);

    /** What is kept for a short while: the count of the menu of a person, and the date of the trademark data. */
    private record Counted(long count, Instant at) {
    }

    private record Dated(String label, Instant at) {
    }

    /** The filters once the request, what the person kept and the defaults of their role are put together. */
    private record Applied(String q, UUID account, String owner, String issue, String brand, String store) {

        UUID ownerId(Actor actor) {
            return switch (owner) {
                case "me" -> actor.accountId();
                case "all", "none" -> null;
                default -> UUID.fromString(owner);
            };
        }

        boolean narrowed() {
            return !q.isEmpty() || account != null || !"all".equals(issue) || !"all".equals(owner) || !brand.isEmpty() || !store.isEmpty();
        }
    }

    private final ListingIndexStore store;
    private final ObjectProvider<QueueService> queue;
    private final WorkspaceAccess access;
    private final ObjectProvider<WorkspaceFamilies> preferences;
    private final ObjectProvider<ProjectStore> projects;
    private final ConsoleMessages messages;
    private final ObjectProvider<CatalogActivations> catalogs;
    private final ObjectProvider<ReviewService> review;
    private final ObjectProvider<QueueProperties> queueProperties;
    private final ScreenAccess screens;
    private final ListingIndexCauses causes;
    private final ObjectProvider<WorkspaceAudit> audit;
    private final Environment environment;
    private final Clock clock;
    private final Map<UUID, Counted> badges = new ConcurrentHashMap<>();
    private volatile Dated catalogDate;

    public ListingIndexScreen(ListingIndexStore store, ObjectProvider<QueueService> queue, WorkspaceAccess access,
                              ObjectProvider<WorkspaceFamilies> preferences, ObjectProvider<ProjectStore> projects, ConsoleMessages messages,
                              ObjectProvider<CatalogActivations> catalogs, ObjectProvider<ReviewService> review,
                              ObjectProvider<QueueProperties> queueProperties, ScreenAccess screens, ListingIndexCauses causes, ObjectProvider<WorkspaceAudit> audit,
                              Environment environment, Clock clock) {
        this.store = store;
        this.queue = queue;
        this.access = access;
        this.preferences = preferences;
        this.projects = projects;
        this.messages = messages;
        this.catalogs = catalogs;
        this.review = review;
        this.queueProperties = queueProperties;
        this.screens = screens;
        this.causes = causes;
        this.audit = audit;
        this.environment = environment;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ the page

    public ListingIndexView of(Viewer viewer, ListingIndexQuery query) {
        Loaded loaded = load(viewer, query, query.page(), query.size());
        long total = loaded.page.total();
        return new ListingIndexView(loaded.projectParam, header(viewer, loaded), loaded.strip, loaded.tab, tabs(loaded), filters(viewer, loaded), loaded.rows,
                Page.of(query.page(), query.size(), total), bulk(viewer, loaded), links(viewer, loaded), empty(loaded, total), loaded.group, groups(loaded),
                loaded.byCause ? ListingIndexCauses.VIEW : "listing", !causes.on() ? List.of() : List.of(new Option("listing", messages.get("app.listings.by.listing")),
                        new Option(ListingIndexCauses.VIEW, messages.get("app.listings.by.cause"))), loaded.causes);
    }

    /** Everything one question reads, so the page and the sheet are made of the same sets. */
    private static final class Loaded {
        String projectParam;
        Actor actor;
        Set<UUID> projectIds = Set.of();
        String tab;
        Applied filters;
        Map<UUID, SetAttention> attention = Map.of();
        List<Unit> units = List.of();
        Counts counts;
        ListingIndexStore.Header header;
        PageOf page;
        List<Row> rows = List.of();
        Strip strip;
        Map<UUID, SellerAccount> accounts = Map.of();
        List<Member> members = List.of();
        boolean queueOn;
        String group = "";
        Scope scope;
        List<UUID> only;
        List<UUID> feedErrors = List.of();
        boolean byCause;
        List<CauseRow> causes = List.of();
    }

    private Loaded load(Viewer viewer, ListingIndexQuery query, int number, int size) {
        Loaded loaded = new Loaded();
        Actor actor = viewer.actor();
        loaded.actor = actor;
        var scope = access.scope(actor, query.project()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        loaded.projectParam = scope.selected() == null ? "all" : scope.selected().toString();
        loaded.projectIds = scope.effective();
        List<SellerAccount> accounts = access.accounts(actor).stream().filter(account -> loaded.projectIds.contains(account.projectId())).toList();
        loaded.accounts = accounts.stream().collect(Collectors.toMap(SellerAccount::id, account -> account, (a, b) -> a, LinkedHashMap::new));
        QueueService work = queue.getIfAvailable();
        loaded.queueOn = work != null;
        String requestedTab = query.tab();
        if (viewer.trademarkReviewer() && (requestedTab == null || requestedTab.isBlank())) {
            requestedTab = "ALL";
        }
        loaded.tab = tab(requestedTab, loaded.queueOn);
        loaded.filters = applied(viewer, query, loaded);
        loaded.byCause = query.byCause() && causes.on();
        if (loaded.projectIds.isEmpty()) {
            loaded.counts = new Counts(Map.of());
            loaded.header = new ListingIndexStore.Header(0, 0, false, List.of());
            loaded.page = new PageOf(List.of(), 0);
            return loaded;
        }
        Instant now = clock.instant();
        if (work != null) {
            loaded.units = work.setUnits(actor, loaded.projectIds);
            loaded.attention = ListingAttention.of(loaded.units, now);
        }
        Applied filters = loaded.filters;
        List<UUID> brandAccounts = filters.brand().isEmpty() ? null : loaded.accounts.values().stream()
                .filter(account -> filters.brand().equalsIgnoreCase(brandOf(account))).map(SellerAccount::id).toList();
        Scope narrowed = new Scope(actor.clientId(), loaded.projectIds, filters.account(), filters.ownerId(actor), "none".equals(filters.owner()), filters.q(),
                brandAccounts, filters.store().isEmpty() ? null : filters.store());
        loaded.scope = narrowed;
        List<UUID> needing = ListingAttention.ordered(loaded.attention);
        loaded.feedErrors = store.feedErrorIds(actor.clientId(), loaded.projectIds);
        List<UUID> byCause = "all".equals(filters.issue()) ? null : "AMAZON_ERROR".equals(filters.issue())
                ? loaded.feedErrors : cause(filters.issue(), loaded.attention);
        loaded.counts = store.counts(narrowed, needing, byCause);
        loaded.header = store.header(actor.clientId(), loaded.projectIds, actor.accountId());
        boolean attentionTab = "ATTENTION".equals(loaded.tab);
        List<UUID> ranked = byCause != null ? (attentionTab ? byCause.stream().filter(needing::contains).toList() : byCause) : needing;
        if (byCause != null || attentionTab) {
            loaded.only = ranked;
        }
        loaded.group = "account".equals(query.group()) || "brand".equals(query.group()) ? query.group() : "";
        if (loaded.byCause) {
            Set<UUID> sets = store.kept(narrowed, TABS.get(loaded.tab), loaded.only == null ? loaded.attention.keySet() : loaded.only);
            var found = causes.page(actor, loaded.units, new ListingIndexCauses.Asked(sets, attentionTab, cause(filters.issue()), filters.account(),
                    "me".equals(filters.owner()), loaded.projectIds.size() == 1 ? loaded.projectIds.iterator().next() : null, commented(loaded)), now, number, size);
            loaded.causes = found.rows();
            loaded.page = new PageOf(List.of(), found.total());
        } else {
            loaded.page = store.page(narrowed, TABS.get(loaded.tab), ranked, loaded.only != null, number, size);
        }
        loaded.members = members(viewer, loaded);
        loaded.rows = loaded.page.rows().stream().map(row -> row(loaded, row)).toList();
        loaded.strip = strip(loaded, now);
        return loaded;
    }

    /** The listings a reviewer wrote on, under the filters of the person; the project goes at the end. */
    private static String commented(Loaded loaded) {
        Applied filters = loaded.filters;
        StringBuilder address = new StringBuilder(AppWebRoutes.LISTINGS.path()).append("?issue=").append(Cause.FEEDBACK).append("&tab=").append(loaded.tab)
                .append("&owner=").append(filters.owner()).append("&account=").append(filters.account() == null ? "" : filters.account());
        Map<String, String> typed = new LinkedHashMap<>();
        typed.put("q", filters.q());
        typed.put("brand", filters.brand());
        typed.put("store", filters.store());
        typed.forEach((name, value) -> address.append(value.isEmpty() ? "" : "&" + name + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8)));
        return address.append("&project=").toString();
    }

    private String tab(String requested, boolean queueOn) {
        String tab = requested == null ? "" : requested.toUpperCase(Locale.ROOT);
        if (!TABS.containsKey(tab)) {
            return queueOn ? "ATTENTION" : "ALL";
        }
        return "ATTENTION".equals(tab) && !queueOn ? "ALL" : tab;
    }

    // ------------------------------------------------------------------ the filters a person keeps

    /** A seller starts with their own work; everyone else with the project's (ADR-073 §9, the same rule as the queue). */
    private static String defaultOwner(Viewer viewer) {
        return viewer.has(ProjectRole.SELLER) && !viewer.has(ProjectRole.LEAD) && !viewer.owner() && !viewer.admin() ? "me" : "all";
    }

    private Applied applied(Viewer viewer, ListingIndexQuery query, Loaded loaded) {
        WorkspaceFamilies kept = preferences.getIfAvailable();
        String stored = kept == null ? null : kept.pref(viewer.clientId(), viewer.accountId(), WorkspaceFamilies.LISTINGS_FILTERS_KEY);
        Map<String, String> saved = parse(stored);
        String owner = pick(query.owner(), saved.get("owner"), defaultOwner(viewer));
        String account = pick(query.account(), saved.get("account"), "");
        String issue = pick(query.issue(), saved.get("issue"), "all");
        owner = validOwner(owner) ? owner : defaultOwner(viewer);
        UUID accountId = null;
        try {
            accountId = account.isBlank() ? null : UUID.fromString(account);
        } catch (IllegalArgumentException e) {
            accountId = null;
        }
        if (accountId != null && !loaded.accounts.containsKey(accountId)) {
            accountId = null;
        }
        issue = "all".equalsIgnoreCase(issue) || (cause(issue) == null && !"AMAZON_ERROR".equalsIgnoreCase(issue)) ? "all" : issue.toUpperCase(Locale.ROOT);
        if (kept != null && query.namesFilters()) {
            String text = "owner=" + owner + ";account=" + (accountId == null ? "" : accountId) + ";issue=" + issue;
            if (!text.equals(stored)) {
                kept.putPref(viewer.clientId(), viewer.accountId(), WorkspaceFamilies.LISTINGS_FILTERS_KEY, text);
            }
        }
        String q = query.q() == null ? "" : query.q().strip();
        return new Applied(q.length() > 120 ? q.substring(0, 120) : q, accountId, owner, issue, query.brand() == null ? "" : query.brand().strip(),
                query.store() == null ? "" : query.store().strip());
    }

    private static String pick(String requested, String saved, String fallback) {
        if (requested != null) {
            return requested.strip();
        }
        return saved != null ? saved : fallback;
    }

    private static boolean validOwner(String owner) {
        if (owner.equals("me") || owner.equals("all") || owner.equals("none")) {
            return true;
        }
        try {
            UUID.fromString(owner);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Map<String, String> parse(String text) {
        Map<String, String> found = new LinkedHashMap<>();
        if (text != null) {
            for (String part : text.split(";")) {
                int at = part.indexOf('=');
                if (at > 0) {
                    found.put(part.substring(0, at), part.substring(at + 1));
                }
            }
        }
        return found;
    }

    private static Cause cause(String code) {
        return switch (code.toUpperCase(Locale.ROOT)) {
            case "TRADEMARK" -> Cause.TRADEMARK;
            case "MISSING" -> Cause.MISSING;
            case "FEEDBACK" -> Cause.FEEDBACK;
            case "BLOCKED" -> Cause.BLOCKED;
            case "ERROR" -> Cause.ERROR;
            case "WATCH" -> Cause.WATCH;
            default -> null;
        };
    }

    private static List<UUID> cause(String code, Map<UUID, SetAttention> attention) {
        Cause cause = cause(code);
        return cause == null ? List.of() : ListingAttention.withCause(attention, cause);
    }

    // ------------------------------------------------------------------ the parts of the view

    private Header header(Viewer viewer, Loaded loaded) {
        boolean mine = defaultOwner(viewer).equals("me");
        String words = messages.get(mine ? "app.listings.sub.mine" : "app.listings.sub.all", mine ? loaded.header.mine() : loaded.header.accounts());
        LocalDate date = trademarkDate();
        if (date != null) {
            words += messages.get("app.listings.sub.date", DateTimeFormatter.ofPattern(messages.get("format.daymonth"), viewer.locale()).format(date));
        }
        return new Header(words);
    }

    private LocalDate trademarkDate() {
        CatalogActivations activations = catalogs.getIfAvailable();
        if (activations == null) {
            return null;
        }
        Instant now = clock.instant();
        Dated kept = catalogDate;
        if (kept == null || Duration.between(kept.at(), now).compareTo(DATE_TTL) > 0) {
            String label;
            try {
                label = activations.current().flatMap(activation -> activations.find(activation.catalogVersion()))
                        .map(version -> version.sourceDate() == null ? "" : version.sourceDate().toString()).orElse("");
            } catch (RuntimeException e) {
                // the date is a nicety of the sub-line: a catalog that cannot be read must not stop the list
                label = "";
            }
            kept = new Dated(label, now);
            catalogDate = kept;
        }
        return kept.label().isEmpty() ? null : LocalDate.parse(kept.label());
    }

    private List<StatusTab> tabs(Loaded loaded) {
        List<StatusTab> tabs = new ArrayList<>();
        for (String code : TABS.keySet()) {
            if (code.equals("ATTENTION") && !loaded.queueOn) {
                continue;
            }
            long count = switch (code) {
                case "ATTENTION" -> loaded.counts.attention();
                case "ALL" -> loaded.counts.all();
                default -> loaded.counts.in(TABS.get(code));
            };
            tabs.add(new StatusTab(code, messages.get("app.listings.tab." + code.toLowerCase(Locale.ROOT)), count));
        }
        return tabs;
    }

    private Filters filters(Viewer viewer, Loaded loaded) {
        List<Option> accounts = new ArrayList<>();
        accounts.add(new Option("", messages.get("app.listings.account.all")));
        loaded.accounts.values().forEach(account -> accounts.add(new Option(account.id().toString(), accountName(account))));
        List<Option> owners = new ArrayList<>();
        owners.add(new Option("me", messages.get("app.listings.owner.me")));
        owners.add(new Option("all", messages.get("app.listings.owner.all")));
        owners.add(new Option("none", messages.get("app.listings.owner.none")));
        loaded.members.stream().filter(member -> member.canOwnListings() && !member.accountId().equals(viewer.accountId()))
                .forEach(member -> owners.add(new Option(member.accountId().toString(), member.email())));
        List<Option> issues = new ArrayList<>();
        issues.add(new Option("all", messages.get("app.listings.cause.all")));
        for (Cause cause : Cause.values()) {
            issues.add(new Option(cause.name(), messages.get("app.listings.cause." + cause.name().toLowerCase(Locale.ROOT))));
        }
        issues.add(new Option("AMAZON_ERROR", messages.get("app.feed.filter")));
        Applied applied = loaded.filters;
        List<Option> brands = new ArrayList<>();
        brands.add(new Option("", messages.get("app.listings.brand.all")));
        loaded.accounts.values().stream().map(ListingIndexScreen::brandOf).filter(brand -> !brand.isEmpty()).sorted(String.CASE_INSENSITIVE_ORDER)
                .collect(Collectors.toCollection(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER))).forEach(brand -> brands.add(new Option(brand, brand)));
        List<Option> stores = new ArrayList<>();
        if (!loaded.header.stores().isEmpty()) {
            stores.add(new Option("", messages.get("app.listings.store.all")));
            loaded.header.stores().forEach(store -> stores.add(new Option(store, store)));
        }
        List<Option> groups = List.of(new Option("", messages.get("app.listings.group.none")), new Option("account", messages.get("app.listings.group.account")),
                new Option("brand", messages.get("app.listings.group.brand")));
        return new Filters(applied.q(), applied.account() == null ? "" : applied.account().toString(), applied.owner(), applied.issue(), List.copyOf(accounts),
                List.copyOf(owners), List.copyOf(issues), applied.brand(), applied.store(), List.copyOf(brands), List.copyOf(stores), groups);
    }

    private static String brandOf(SellerAccount account) {
        return account.brand() == null ? "" : account.brand().strip();
    }

    /** The subtotals by account or by brand, when the person asked for them: one statement, whatever the number of groups. */
    private List<Group> groups(Loaded loaded) {
        if (loaded.group.isEmpty() || loaded.scope == null) {
            return List.of();
        }
        List<UUID> fix = loaded.attention.values().stream().filter(set -> set.items().stream().anyMatch(item -> item.severity() == ListingAttention.Severity.NOW))
                .map(SetAttention::rootId).toList();
        List<UUID> watch = loaded.attention.keySet().stream().filter(id -> !fix.contains(id)).toList();
        boolean byBrand = "brand".equals(loaded.group);
        Map<String, Group> found = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ListingIndexStore.AccountLevels levels : store.levels(loaded.scope, TABS.get(loaded.tab), loaded.only, fix, watch)) {
            SellerAccount account = loaded.accounts.get(levels.accountId());
            String filter = byBrand ? (account == null ? "" : brandOf(account)) : levels.accountId().toString();
            String label = byBrand ? (filter.isEmpty() ? messages.get("app.listings.group.nobrand") : filter)
                    : account == null ? "" : accountName(account);
            found.merge(byBrand ? filter : label + filter, new Group(filter, label, levels.listings(), levels.fix(), levels.watch(), levels.unchecked()),
                    (a, b) -> new Group(a.filter(), a.label(), a.listings() + b.listings(), a.fix() + b.fix(), a.watch() + b.watch(), a.unchecked() + b.unchecked()));
        }
        return List.copyOf(found.values());
    }

    private String accountName(SellerAccount account) {
        return account.brand() == null || account.brand().isBlank() ? account.name() : account.name() + " · " + account.brand();
    }

    private Row row(Loaded loaded, ListingIndexStore.Row row) {
        SellerAccount account = loaded.accounts.get(row.accountId());
        String market = messages.getOrDefault("queue.market." + row.marketplace().name().toLowerCase(Locale.ROOT), row.marketplace().name());
        SetAttention attention = loaded.attention.get(row.id());
        List<Item> items = attention == null ? List.of() : attention.items();
        Issue issue = items.isEmpty() ? null : issue(items.get(0));
        return new Row(row.id().toString(), row.sku(), row.title() == null ? "" : row.title(), row.variants(),
                new Account(row.accountId().toString(), account == null ? row.accountName() : accountName(account), market), issue,
                Math.max(0, items.size() - 1), status(row.status()), row.updatedAt() == null ? null : row.updatedAt().truncatedTo(ChronoUnit.SECONDS).toString(),
                row.updatedAt() == null ? "" : ConsoleDates.dateTime(messages, row.updatedAt()), action(loaded, row, attention), level(row.unchecked(), attention), loaded.feedErrors.contains(row.id()));
    }

    /** "Chưa kiểm" before anything an older result said; then "Cần sửa ngay" for a cause to fix now, "Nên xem" for any other, else "Ổn". */
    private Coded level(boolean unchecked, SetAttention attention) {
        String code = unchecked ? "UNCHECKED" : attention == null ? "OK"
                : attention.items().stream().anyMatch(item -> item.severity() == ListingAttention.Severity.NOW) ? "FIX" : "WATCH";
        return new Coded(code, messages.get("app.level." + code.toLowerCase(Locale.ROOT)));
    }

    private Coded status(ListingStatus status) {
        return ListingLabels.status(messages, status);
    }

    private Issue issue(Item item) {
        String label = switch (item.cause()) {
            case BLOCKED -> messages.get("app.listings.issue.blocked");
            case TRADEMARK -> messages.get(item.severity() == ListingAttention.Severity.NOW ? "app.listings.issue.trademark.now"
                    : "app.listings.issue.trademark.watch", item.argument());
            case MISSING -> messages.get("app.listings.issue.missing", item.count());
            case ERROR -> messages.get("app.listings.issue.error", messages.getOrDefault("rules.name." + item.argument(), item.argument()));
            case FEEDBACK -> item.count() > 0 ? messages.get("app.listings.issue.feedback", item.count()) : messages.get("app.listings.issue.feedback.sent");
            case WATCH -> messages.get("app.listings.issue.watch", messages.getOrDefault("rules.name." + item.argument(), item.argument()));
        };
        return new Issue(item.cause().name(), label, item.severity().name());
    }

    /** The next step with a set: what deals with the cause the row names, else what its status waits for. */
    private Action action(Loaded loaded, ListingIndexStore.Row row, SetAttention attention) {
        String page = open(row.id());
        if (attention != null) {
            // what holds a set back from the export is dealt with by dealing with its cause
            Item worst = attention.items().stream().filter(item -> item.cause() != Cause.BLOCKED).findFirst().orElseThrow();
            return switch (worst.cause()) {
                // the notes of a reviewer are read on the page of the set: the review page itself is only for who reviews it (ADR-072)
                case FEEDBACK -> new Action("FEEDBACK", messages.get("app.listings.action.feedback"), page);
                case MISSING -> new Action("FILL", messages.get("app.listings.action.fill"), page);
                default -> worst.severity() == ListingAttention.Severity.NOW ? new Action("FIX", messages.get("app.listings.action.fix"), page)
                        : new Action("LOOK", messages.get("app.listings.action.look"), page);
            };
        }
        if (row.status() == ListingStatus.READY_TO_EXPORT || row.status() == ListingStatus.APPROVED) {
            return new Action("EXPORT", messages.get("app.listings.action.export"), setExport() + "?member=" + row.id());
        }
        SellerAccount account = loaded.accounts.get(row.accountId());
        boolean writing = row.status() == ListingStatus.DRAFT || row.status() == ListingStatus.CHANGES_REQUESTED;
        if (writing && !row.unchecked() && account != null && access.projects().can(loaded.actor, Operation.EDIT, account.projectId(), row.ownerId())) {
            return review.getIfAvailable() != null && ReviewTransitions.requiredBy(access.projects().storedSettings(loaded.actor, account.projectId()))
                    ? new Action("SEND", messages.get("app.listings.action.send"), page) : new Action("READY", messages.get("app.listings.action.ready"), page);
        }
        return new Action("OPEN", messages.get("app.listings.action.open"), page);
    }

    /** The page of a set or of a listing that stands alone: "Sửa listing" of the app, whichever listing of the set is named. */
    private static String open(UUID listingId) {
        return AppWebRoutes.LISTINGS.path() + "/" + listingId;
    }

    /**
     * The strip: the most urgent live listing with a trademark to fix now, among the sets the person's filters keep. It says the SKU, the mark and where the mark
     * is; the button opens the listing at the page of its findings.
     */
    private Strip strip(Loaded loaded, Instant now) {
        Applied filters = loaded.filters;
        UUID owner = filters.ownerId(loaded.actor);
        List<Unit> kept = loaded.units.stream().filter(unit -> switch (filters.owner()) {
            case "all" -> true;
            case "none" -> unit.ownerId() == null;
            default -> Objects.equals(unit.ownerId(), owner);
        }).filter(unit -> filters.account() == null || filters.account().equals(unit.accountId())).toList();
        Optional<ListingAttention.Live> live = ListingAttention.live(kept, now);
        if (live.isEmpty()) {
            return null;
        }
        Unit unit = live.get().unit();
        QueueService work = queue.getIfAvailable();
        List<String> places = new ArrayList<>();
        int listings = unit.rows();
        if (work != null) {
            var hits = work.targets(loaded.actor, unit.projectId(), Kind.MARK, unit.key(), false).stream()
                    .filter(hit -> hit.accountId().equals(unit.accountId()) && Objects.equals(hit.family(), unit.family())).toList();
            hits.stream().map(hit -> hit.field()).filter(Objects::nonNull).distinct().limit(3).forEach(field -> places.add(fieldLabel(field)));
            listings = (int) hits.stream().map(hit -> hit.listingId()).distinct().count();
        }
        String mark = unit.mark() == null ? "" : unit.mark();
        String where = places.isEmpty() ? messages.get("app.listings.strip.in", Math.max(1, listings))
                : messages.get("app.listings.strip.at", String.join(", ", places), Math.max(1, listings));
        String text = messages.get("app.listings.strip", unit.rootSku(), mark, where);
        if (live.get().others() > 0) {
            text += " " + messages.get("app.listings.strip.others", live.get().others());
        }
        return new Strip(text, new StripLink(messages.get("app.listings.strip.fix"), stripHref(unit)));
    }

    private String stripHref(Unit unit) {
        return open(unit.rootId());
    }

    private String fieldLabel(String path) {
        if (path.startsWith("col:")) {
            return path;
        }
        int bracket = path.indexOf('[');
        String base = bracket < 0 ? path : path.substring(0, bracket);
        String label = messages.getOrDefault("workspace.audit.field." + base, base);
        if (bracket > 0 && path.endsWith("]")) {
            try {
                return label + " " + (Integer.parseInt(path.substring(bracket + 1, path.length() - 1)) + 1);
            } catch (NumberFormatException e) {
                return label;
            }
        }
        return label;
    }

    private Bulk bulk(Viewer viewer, Loaded loaded) {
        Actor actor = loaded.actor;
        boolean edits = viewer.owner() || viewer.admin() || viewer.has(ProjectRole.SELLER) || viewer.has(ProjectRole.LEAD);
        boolean send = edits && review.getIfAvailable() != null;
        QueueService work = queue.getIfAvailable();
        boolean assign = work != null && loaded.projectIds.stream().anyMatch(project -> work.mayAssign(actor, project));
        List<Option> assignees = assign && loaded.projectIds.size() == 1
                ? loaded.members.stream().filter(member -> member.role() == ProjectRole.SELLER || member.role() == ProjectRole.LEAD)
                        .map(member -> new Option(member.accountId().toString(), member.email())).toList()
                : List.of();
        boolean export = access.projects() != null && access.projects().canAnywhere(actor, Operation.EXPORT);
        boolean copy = access.projects() != null && access.projects().canAnywhere(actor, Operation.IMPORT);
        boolean fix = work != null && loaded.projectIds.stream().anyMatch(project -> work.mayFix(actor, project, true));
        return new Bulk(send, assign, export, copy, fix, assignees, edits && audit.getIfAvailable() != null);
    }

    private Links links(Viewer viewer, Loaded loaded) {
        boolean mayWrite = access.projects() != null && access.projects().canAnywhere(loaded.actor, Operation.IMPORT);
        // the form of a new listing is a page of /app once the page of a listing is (ADR-094, step 7f); until then it is the Console's
        boolean here = environment.getProperty("listing-guard.workspace.families.enabled", Boolean.class, false)
                && environment.getProperty("listing-guard.workspace.listing-page.enabled", Boolean.class, false);
        String create = mayWrite && screens.open(viewer, ScreenId.LISTING_NEW) ? (here ? AppWebRoutes.LISTINGS.path() + "/new" : ScreenId.LISTING_NEW.path()) : null;
        String file = !screens.open(viewer, ScreenId.IMPORT) ? null
                : AppWebRoutes.IMPORT.path();
        return new Links(create, file, setExport(), "/app-api/listings/export");
    }

    /** Where chosen sets are exported: "Xuất file" of the app. */
    private String setExport() {
        return AppWebRoutes.EXPORT.path() + "/sets";
    }

    private Empty empty(Loaded loaded, long total) {
        if (total > 0) {
            return null;
        }
        if (!loaded.header.any()) {
            return new Empty("FIRST_TIME");
        }
        return new Empty(loaded.filters.narrowed() && loaded.counts.all() == 0 ? "FILTERED" : "TAB");
    }

    /** The people of the project, when one is in view and the viewer may give work to them or filter by them. */
    private List<Member> members(Viewer viewer, Loaded loaded) {
        ProjectStore people = projects.getIfAvailable();
        if (people == null || loaded.projectIds.size() != 1 || !(viewer.has(ProjectRole.LEAD) || viewer.owner() || viewer.admin())) {
            return List.of();
        }
        return people.members(loaded.actor.clientId(), loaded.projectIds.iterator().next());
    }

    // ------------------------------------------------------------------ the sheet

    /**
     * The sets the filters keep, as text to paste into a Sheet (tab-separated) or to download (comma-separated): SKU, name, account, what needs attention and the
     * status. At most {@value #SHEET_MAX} sets. A cell that a spreadsheet would read as a formula starts with a quote.
     */
    public String sheet(Viewer viewer, ListingIndexQuery query, boolean csv) {
        Loaded loaded = load(viewer, query, 1, SHEET_MAX);
        List<List<String>> lines = new ArrayList<>();
        lines.add(List.of("SKU", messages.get("app.listings.sheet.name"), messages.get("app.listings.col.account"), messages.get("app.listings.col.issue"),
                messages.get("app.listings.col.status")));
        for (Row row : loaded.rows) {
            lines.add(List.of(row.sku(), row.title(), row.account().name(), row.issue() == null ? "" : row.issue().label(), row.status().label()));
        }
        String separator = csv ? "," : "\t";
        StringBuilder text = new StringBuilder();
        for (List<String> line : lines) {
            text.append(line.stream().map(cell -> cell(cell, csv)).collect(Collectors.joining(separator))).append(csv ? "\r\n" : "\n");
        }
        return text.toString();
    }

    private static String cell(String value, boolean csv) {
        String text = value == null ? "" : value;
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        if (csv) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
    }

    // ------------------------------------------------------------------ the count of the menu

    /** How many sets need attention for this person, as the tab "Cần xử lý" counts them; kept for the time of the badge of the queue. */
    public long attentionCount(Viewer viewer) {
        QueueService work = queue.getIfAvailable();
        if (work == null || access.projects() == null) {
            return 0;
        }
        Instant now = clock.instant();
        Counted kept = badges.get(viewer.accountId());
        QueueProperties properties = queueProperties.getIfAvailable();
        Duration ttl = properties == null ? Duration.ofSeconds(60) : properties.badgeTtl();
        if (kept != null && Duration.between(kept.at(), now).compareTo(ttl) < 0) {
            return kept.count();
        }
        Actor actor = viewer.actor();
        List<UUID> visible = access.projects().visibleProjects(actor).stream().map(project -> project.id()).toList();
        long count = 0;
        if (!visible.isEmpty()) {
            boolean mine = defaultOwner(viewer).equals("me");
            List<Unit> units = work.setUnits(actor, visible).stream().filter(unit -> !mine || actor.accountId().equals(unit.ownerId())).toList();
            count = ListingAttention.ordered(ListingAttention.of(units, now)).size();
        }
        if (badges.size() > 10_000) {
            badges.clear();
        }
        badges.put(viewer.accountId(), new Counted(count, now));
        return count;
    }

    /** Forgets the counts, after something a person did here changed them. */
    public void forgetCounts() {
        badges.clear();
    }
}
