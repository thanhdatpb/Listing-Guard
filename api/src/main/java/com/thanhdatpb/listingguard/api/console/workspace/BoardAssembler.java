package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ChartModel;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Block;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Board;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Chart;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.ProjectCard;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Table;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardProperties;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader.Count;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader.Part;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardRollupStore;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardsEnabled;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileProperties;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Tier;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueStore;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/**
 * Puts a board (ADR-074) together from what {@link DashboardReader} reads for the projects the caller was allowed to see: it adds nothing up that was not
 * counted, writes every number in the reader's language and gives each number that stands for a list the address of that list, filtered the same way.
 */
@Component
@DashboardsEnabled
class BoardAssembler {

    /** The weeks of the trend, ending with the week of today. */
    static final int TREND_WEEKS = 12;
    /** The most changes of the catalog or a watchlist, and the most accounts below full coverage, a board lists: more would pass the 150 KB of a page. */
    static final int MAX_TRIGGERS = 12;
    static final int MAX_TEMPLATES = 15;
    /** How many rules and marks that block are named for each project. */
    private static final int TOP = 5;
    /** The window of the changes of level that followed feedback (ADR-073 §9). */
    private static final Duration CHANGE_WINDOW = Duration.ofDays(30);

    private final DashboardReader reader;
    private final DashboardRollupStore store;
    private final DashboardProperties properties;
    private final QueueStore queue;
    private final WorkspaceAccess access;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final Clock clock;
    private final ObjectProvider<RuleProfileProperties> profileProperties;
    private final ObjectProvider<RuleProfileStore> profileStore;
    private final boolean templateRequirements;
    private final boolean ruleProfiles;
    /** The review (ADR-072), when it exists: a board shows its parts only while a project the person sees asks for one (FLAT-1). */
    private final ObjectProvider<ReviewConsole> reviews;

    BoardAssembler(DashboardReader reader, DashboardRollupStore store, DashboardProperties properties, QueueStore queue, WorkspaceAccess access,
                   ConsoleAccountRoles roles, ConsoleMessages messages, Clock clock, ObjectProvider<RuleProfileProperties> profileProperties,
                   ObjectProvider<RuleProfileStore> profileStore,
                   @Value("${listing-guard.workspace.template-requirements.enabled:false}") boolean templateRequirements,
                   @Value("${listing-guard.workspace.rule-profiles.enabled:false}") boolean ruleProfiles, ObjectProvider<ReviewConsole> review) {
        this.reader = reader;
        this.store = store;
        this.properties = properties;
        this.queue = queue;
        this.access = access;
        this.roles = roles;
        this.messages = messages;
        this.clock = clock;
        this.profileProperties = profileProperties;
        this.profileStore = profileStore;
        this.templateRequirements = templateRequirements;
        this.ruleProfiles = ruleProfiles;
        this.reviews = review;
    }

    /** What one request reads once, and the few ways it adds it up. */
    private final class Page {

        final Actor actor;
        final List<Project> projects;
        final int days;
        final List<UUID> ids;
        final Map<UUID, String> names;
        final List<Count> counts;
        final List<DashboardReader.Tiered> tiers;
        final Map<UUID, DashboardReader.Waiting> waiting;
        final List<DashboardReader.Risks> risks;
        final Instant since;
        /** Whether a project the person sees asks for a review: only then the board shows what waits for one, what was sent and the chart of it (FLAT-1). */
        final boolean review;
        final NumberFormat number = NumberFormat.getIntegerInstance(LocaleContextHolder.getLocale());

        Page(Actor actor, List<Project> projects, int days) {
            this.actor = actor;
            this.projects = projects;
            this.days = days;
            this.ids = projects.stream().map(Project::id).toList();
            this.names = projects.stream().collect(Collectors.toMap(Project::id, Project::name, (a, b) -> a, LinkedHashMap::new));
            LocalDate today = store.today();
            // the period is of whole days in the zone of the boards, today among them
            LocalDate first = today.minusDays(days - 1L);
            this.since = first.atStartOfDay(properties.zone()).toInstant();
            RuleProfileProperties settings = profileProperties.getIfAvailable();
            int feedbackDays = settings == null ? 90 : Math.min(settings.feedbackDays(), properties.historyDays());
            this.counts = reader.counts(actor.clientId(), ids, first, today.minusDays(feedbackDays - 1L));
            DashboardReader.Work work = reader.work(actor.clientId(), ids, since, clock.instant());
            this.tiers = work.groups();
            this.waiting = work.waiting().stream().collect(Collectors.toMap(DashboardReader.Waiting::projectId, Function.identity()));
            this.risks = reader.risks(actor.clientId(), ids, since);
            ReviewConsole console = reviews.getIfAvailable();
            this.review = console != null && console.anyRequired(actor);
        }

        long sum(Part part, Predicate<Count> wanted) {
            return counts.stream().filter(c -> c.part() == part && wanted.test(c)).mapToLong(Count::value).sum();
        }

        long now(UUID project, String metric) {
            return sum(Part.NOW, c -> c.projectId().equals(project) && c.metric().equals(metric));
        }

        long period(UUID project, String metric) {
            return sum(Part.PERIOD, c -> c.projectId().equals(project) && c.metric().equals(metric));
        }

        String text(long value) {
            return number.format(value);
        }

        /** A figure that opens its list, and says it needs a look, only when there is something in it. */
        Figure figure(String code, String label, long value, String href, String severity) {
            return new Figure(code, label, text(value), value > 0 ? href : null, value > 0 ? severity : null, null);
        }
    }

    Board board(Actor actor, List<Project> projects, int days, boolean portfolio, Set<UUID> led) {
        Page page = new Page(actor, projects, days);
        List<ProjectCard> cards = cards(page, led);
        List<Table> breakdown = List.of();
        String peopleHidden = null;
        if (!portfolio) {
            Project project = projects.get(0);
            boolean people = !"false".equals(access.projects().storedSettings(actor, project.id()).get(ProjectSettings.DASHBOARD_PEOPLE));
            breakdown = breakdown(page, project, people);
            peopleHidden = people ? null : messages.get("dash.people.hidden");
        }
        List<DashboardReader.Coverage> coverage = templateRequirements ? reader.coverage(actor.clientId(), page.ids) : List.of();
        List<DashboardReader.Coverage> below = coverage.stream().filter(c -> !c.complete()).toList();
        String templateText = !templateRequirements ? messages.get("dash.template.off") : coverage.isEmpty() ? messages.get("dash.template.none")
                : below.isEmpty() ? messages.get("dash.template.all", coverage.size()) : messages.get("dash.template.below", below.size(), coverage.size());
        Accuracy accuracy = accuracy(page);
        return new Board(portfolio, cards, overview(page), breakdown, peopleHidden, trademarkFigures(page), triggers(page), accuracy.figures(), accuracy.rules(),
                accuracy.changes(), templateText, below.isEmpty() ? null : templates(page, below), charts(page), topRules(page), topMarks(page));
    }

    // ------------------------------------------------------------------ the addresses

    private static String list(UUID project, String more) {
        return "/console/workspace?project=" + project + "&view=family" + more;
    }

    private static String queueOf(UUID project, Tier tier) {
        return "/console/workspace/queue?project=" + project + "&scope=all" + (tier == null ? "" : "&tier=" + tier.name());
    }

    private static String review(UUID project) {
        return "/console/workspace/review?project=" + project;
    }

    private static String changes(UUID project) {
        return "/console/workspace/changes?project=" + project;
    }

    // ------------------------------------------------------------------ where the work waits

    private List<ProjectCard> cards(Page page, Set<UUID> led) {
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        List<Project> ordered = new ArrayList<>(page.projects);
        // the project whose oldest set has waited the longest comes first; without a set that waits, by name
        ordered.sort(Comparator.comparingLong((Project p) -> page.waiting.containsKey(p.id()) ? page.waiting.get(p.id()).oldestSeconds() : -1).reversed()
                .thenComparing(p -> p.name().toLowerCase(Locale.ROOT)));
        List<ProjectCard> cards = new ArrayList<>();
        for (Project project : ordered) {
            UUID id = project.id();
            DashboardReader.Waiting waiting = page.waiting.get(id);
            List<Figure> stuck = new ArrayList<>();
            if (page.review) {
                stuck.add(page.figure("waiting", messages.get("dash.figure.waiting"), waiting == null ? 0 : waiting.sets(), review(id), null));
                stuck.add(Figure.of("wait-median", messages.get("dash.figure.wait.median"), waiting == null ? "—" : duration(waiting.medianSeconds())));
                stuck.add(new Figure("wait-oldest", messages.get("dash.figure.wait.oldest"), waiting == null ? "—" : duration(waiting.oldestSeconds()), null,
                        waiting != null && waiting.oldestSeconds() >= 3 * 86_400 ? "caution" : null, null));
            }
            stuck.add(page.figure("new-children", messages.get("dash.figure.new.children"), page.now(id, "new_children"), changes(id), null));
            stuck.add(page.figure("blocked", messages.get("dash.figure.blocked"), page.now(id, "sets_blocked"), list(id, "&check=BLOCKED"), "severe"));
            stuck.add(page.figure("new-risk", messages.get("dash.figure.new.risk"), page.now(id, "sets_new_risk"), list(id, "&check=NEW_RISK"), "severe"));

            List<Figure> statuses = new ArrayList<>();
            for (ListingStatus status : ListingStatus.values()) {
                long sets = page.sum(Part.NOW, c -> c.projectId().equals(id) && c.metric().equals("sets") && c.dim().equals(status.name()));
                boolean always = status == ListingStatus.DRAFT || status == ListingStatus.EXPORTED
                        || page.review && (status == ListingStatus.IN_REVIEW || status == ListingStatus.APPROVED);
                if (sets > 0 || always) {
                    statuses.add(page.figure("status-" + status.name().toLowerCase(Locale.ROOT), labels.status(status), sets,
                            list(id, "&status=" + status.name()), null));
                }
            }
            statuses.add(page.figure("changed", messages.get("dash.figure.changed"), page.now(id, "sets_changed"), changes(id), "caution"));

            List<Figure> work = new ArrayList<>();
            for (Tier tier : Tier.values()) {
                long open = page.tiers.stream().filter(t -> t.projectId().equals(id) && t.tier().equals(tier.name())).mapToLong(DashboardReader.Tiered::open).sum();
                String severity = tier == Tier.TRADEMARK_HIGH || tier == Tier.ERROR ? "severe" : tier == Tier.REVIEW ? null : "caution";
                work.add(page.figure("tier-" + tier.name().toLowerCase(Locale.ROOT), messages.get("queue.tier." + tier.name().toLowerCase(Locale.ROOT)), open,
                        queueOf(id, tier), severity));
            }
            work.add(Figure.of("groups-resolved", messages.get("dash.figure.groups_resolved"),
                    page.text(page.tiers.stream().filter(t -> t.projectId().equals(id)).mapToLong(DashboardReader.Tiered::resolved).sum())));

            List<Figure> done = new ArrayList<>();
            for (String metric : page.review ? List.of("sent", "approved", "sent_back") : List.<String>of()) {
                done.add(Figure.of(metric.replace('_', '-'), messages.get("dash.figure." + metric), page.text(page.period(id, metric))));
            }
            long whole = page.sum(Part.PERIOD, c -> c.projectId().equals(id) && c.metric().equals("export_sets") && !partial(c.dim()));
            long part = page.sum(Part.PERIOD, c -> c.projectId().equals(id) && c.metric().equals("export_sets") && partial(c.dim()));
            done.add(new Figure("export-sets", messages.get("dash.figure.export_sets"), page.text(whole + part), null, null,
                    messages.get("dash.figure.export.note", page.text(whole), page.text(part), page.text(page.period(id, "export_rows")),
                            page.text(page.period(id, "export_files")))));
            done.add(Figure.of("gate-opened", messages.get("dash.figure.gate_opened"), page.text(page.period(id, "gate_opened"))));
            done.add(Figure.of("false-positive", messages.get("dash.figure.false_positive"), page.text(page.period(id, "false_positive"))));
            long runs = page.counts.stream().filter(c -> c.part() == Part.PERIOD && c.projectId().equals(id) && c.metric().equals("bulk_rows"))
                    .map(Count::dim).distinct().count();
            done.add(new Figure("bulk-runs", messages.get("dash.figure.bulk.runs"), page.text(runs), null, null,
                    messages.get("dash.figure.bulk.note", page.text(page.period(id, "bulk_rows")))));

            cards.add(new ProjectCard(id, project.name(), "/console/workspace/dashboard?project=" + id + "&days=" + page.days, !led.contains(id),
                    !project.enabled(), List.of(new Block("stuck", messages.get("dash.block.stuck"), stuck),
                    new Block("statuses", messages.get("dash.block.statuses"), statuses), new Block("work", messages.get("dash.block.work"), work),
                    new Block("period", messages.get("dash.block.period", page.days), done))));
        }
        return cards;
    }

    /** An export of only some children of its sets (ADR-070: what changed, or what has findings); any other export took what was chosen as whole. */
    private static boolean partial(String scope) {
        return "CHANGED".equals(scope) || "FINDINGS".equals(scope);
    }

    private Table overview(Page page) {
        List<List<Cell>> rows = new ArrayList<>();
        for (Project project : page.projects) {
            UUID id = project.id();
            DashboardReader.Waiting waiting = page.waiting.get(id);
            long open = page.tiers.stream().filter(t -> t.projectId().equals(id)).mapToLong(DashboardReader.Tiered::open).sum();
            rows.add(List.of(Cell.text(project.name()), Cell.number(page.text(page.now(id, "sets"))),
                    Cell.number(page.text(waiting == null ? 0 : waiting.sets())), Cell.number(waiting == null ? "—" : duration(waiting.oldestSeconds())),
                    Cell.number(page.text(page.now(id, "new_children"))), Cell.number(page.text(page.now(id, "sets_blocked"))),
                    Cell.number(page.text(page.now(id, "sets_new_risk"))), Cell.number(page.text(open)), Cell.number(page.text(page.period(id, "approved"))),
                    Cell.number(page.text(page.period(id, "export_sets")))));
        }
        return new Table("board-overview", messages.get("dash.overview.caption"), List.of(text("dash.col.project"), number("dash.col.sets"),
                number("dash.figure.waiting"), number("dash.figure.wait.oldest"), number("dash.figure.new.children"), number("dash.figure.blocked"),
                number("dash.figure.new.risk"), number("dash.col.open.groups"), number("dash.figure.approved"), number("dash.figure.export_sets")), rows,
                messages.get("dash.empty.rows"));
    }

    private Column text(String key) {
        return new Column(messages.get(key), false);
    }

    private Column number(String key) {
        return new Column(messages.get(key), true);
    }

    private List<Table> breakdown(Page page, Project project, boolean people) {
        UUID id = project.id();
        List<SellerAccount> accounts = access.accounts(page.actor).stream().filter(a -> id.equals(a.projectId())).toList();
        List<DashboardReader.Detail> details = reader.details(page.actor.clientId(), id, page.since);
        Map<String, DashboardReader.Detail> byKey = details.stream().collect(Collectors.toMap(d -> d.scope() + d.id(), Function.identity()));
        List<Table> tables = new ArrayList<>();

        Map<UUID, List<SellerAccount>> brands = accounts.stream().filter(a -> a.brandId() != null)
                .collect(Collectors.groupingBy(SellerAccount::brandId, LinkedHashMap::new, Collectors.toList()));
        List<List<Cell>> rows = new ArrayList<>();
        brands.forEach((brand, of) -> {
            Set<UUID> ids = of.stream().map(SellerAccount::id).collect(Collectors.toSet());
            // a brand has no filter on the lists: its numbers open nothing, those of its accounts below do
            rows.add(row(page, Cell.text(of.get(0).brand()), c -> id.equals(c.projectId()) && ids.contains(c.accountId()), null, byKey.get("BRAND" + brand)));
        });
        tables.add(new Table("board-brands", messages.get("dash.by.brand"), breakdownColumns("dash.col.brand"), rows, messages.get("dash.empty.brands")));

        List<List<Cell>> accountRows = new ArrayList<>();
        for (SellerAccount account : accounts) {
            String href = list(id, "&account=" + account.id());
            accountRows.add(row(page, Cell.link(account.name(), href), c -> account.id().equals(c.accountId()), href, byKey.get("ACCOUNT" + account.id())));
        }
        tables.add(new Table("board-accounts", messages.get("dash.by.account"), breakdownColumns("dash.col.account"), accountRows,
                messages.get("dash.empty.accounts")));

        if (people) {
            Map<UUID, String> emails = roles.emails(page.actor.clientId());
            Set<UUID> sellers = new LinkedHashSet<>();
            page.counts.stream().filter(c -> c.part() != Part.FEEDBACK && id.equals(c.projectId())
                    && (c.metric().equals("sets") || c.metric().equals("sent_back") || c.metric().equals("sent"))).forEach(c -> sellers.add(c.ownerId()));
            details.stream().filter(d -> d.scope().equals("SELLER")).forEach(d -> sellers.add(d.id()));
            List<List<Cell>> sellerRows = new ArrayList<>();
            sellers.stream().sorted(Comparator.comparing((UUID s) -> DashboardRollupStore.NOBODY.equals(s))
                    .thenComparing(s -> emails.getOrDefault(s, "").toLowerCase(Locale.ROOT))).forEach(seller -> {
                        boolean nobody = DashboardRollupStore.NOBODY.equals(seller);
                        String href = list(id, "&owner=" + (nobody ? "none" : seller.toString()));
                        String name = nobody ? messages.get("dash.seller.none") : emails.getOrDefault(seller, messages.get("lrv.person.gone"));
                        sellerRows.add(row(page, Cell.link(name, href), c -> id.equals(c.projectId()) && seller.equals(c.ownerId()), href,
                                byKey.get("SELLER" + seller)));
                    });
            tables.add(new Table("board-sellers", messages.get("dash.by.seller"), breakdownColumns("dash.col.seller"), sellerRows,
                    messages.get("dash.empty.sellers")));
        }
        return tables;
    }

    private List<Column> breakdownColumns(String first) {
        return List.of(new Column(messages.get(first), false), number("dash.col.sets"), number("dash.figure.sent_back"), number("dash.col.wait.median"),
                number("dash.col.open.groups"));
    }

    private List<Cell> row(Page page, Cell name, Predicate<Count> mine, String href, DashboardReader.Detail detail) {
        long sets = page.sum(Part.NOW, c -> mine.test(c) && c.metric().equals("sets"));
        return List.of(name, Cell.number(page.text(sets), sets > 0 ? href : null),
                Cell.number(page.text(page.sum(Part.PERIOD, c -> mine.test(c) && c.metric().equals("sent_back")))),
                Cell.number(detail == null || detail.medianSeconds() < 0 ? "—" : duration(detail.medianSeconds())),
                Cell.number(page.text(detail == null ? 0 : detail.groups())));
    }

    // ------------------------------------------------------------------ trademarks

    private List<Figure> trademarkFigures(Page page) {
        List<DashboardReader.Risks> totals = page.risks.stream().filter(r -> r.kind() == null).toList();
        long listings = totals.stream().mapToLong(DashboardReader.Risks::listings).sum();
        long resolved = totals.stream().mapToLong(DashboardReader.Risks::resolved).sum();
        long current = page.sum(Part.NOW, c -> c.metric().equals("sets_new_risk"));
        return List.of(new Figure("risk-current", messages.get("dash.tm.current"), page.text(current), null, current > 0 ? "severe" : null, null),
                new Figure("risk-listings", messages.get("dash.tm.listings", page.days), page.text(listings), null, null, null),
                new Figure("risk-resolved", messages.get("dash.tm.resolved"), page.text(resolved), null, null,
                        messages.get("dash.tm.open", page.text(listings - resolved))));
    }

    private Table triggers(Page page) {
        List<List<Cell>> rows = new ArrayList<>();
        DateTimeFormatter day = DateTimeFormatter.ofPattern(messages.get("dash.format.date")).withZone(properties.zone());
        long changes = page.risks.stream().filter(r -> r.kind() != null).count();
        for (DashboardReader.Risks risk : page.risks) {
            if (risk.kind() != null && rows.size() < MAX_TRIGGERS) {
                // a watchlist's version is a hash: its day says which change it was; a catalog has a name
                String change = "CATALOG".equals(risk.kind()) ? messages.get("dash.tm.trigger.catalog", risk.version())
                        : messages.get("dash.tm.trigger.watchlist");
                rows.add(List.of(Cell.text(change), Cell.text(day.format(risk.firstAt())), Cell.link(page.names.get(risk.projectId()),
                        queueOf(risk.projectId(), null)), Cell.number(page.text(risk.listings())), Cell.number(page.text(risk.resolved())),
                        Cell.number(risk.medianSeconds() < 0 ? "—" : duration(risk.medianSeconds()))));
            }
        }
        for (DashboardReader.Risks total : page.risks) {
            if (total.kind() == null) {
                String name = page.names.get(total.projectId());
                rows.add(List.of(Cell.text(messages.get("dash.tm.total", name)), Cell.text("—"), Cell.text(name), Cell.number(page.text(total.listings())),
                        Cell.number(page.text(total.resolved())), Cell.number(total.medianSeconds() < 0 ? "—" : duration(total.medianSeconds()))));
            }
        }
        String caption = changes > MAX_TRIGGERS ? messages.get("dash.tm.caption.part", MAX_TRIGGERS, changes) : messages.get("dash.tm.caption");
        return new Table("board-triggers", caption, List.of(text("dash.tm.col.change"), text("dash.tm.col.first"), text("dash.col.project"),
                number("dash.tm.col.listings"), number("dash.tm.col.resolved"), number("dash.tm.col.median")), rows, messages.get("dash.tm.empty"));
    }

    // ------------------------------------------------------------------ how far the warnings can be believed

    private record Accuracy(List<Figure> figures, Table rules, Table changes) {
    }

    private record Line(UUID project, String key, long verdicts, long falsePositives, double rate, boolean review) {
    }

    private Accuracy accuracy(Page page) {
        RuleProfileProperties settings = profileProperties.getIfAvailable();
        double threshold = settings == null ? 0.20 : settings.falsePositiveThreshold();
        int enough = settings == null ? 10 : settings.minVerdicts();
        // the verdicts of the workspace by project and rule, and where the rule profiles are on the client's verdicts of the API beside them, as their page counts
        Map<UUID, Map<String, long[]>> rules = new LinkedHashMap<>();
        for (Count c : page.counts) {
            if (c.part() == Part.FEEDBACK) {
                long[] found = rules.computeIfAbsent(c.projectId(), k -> new LinkedHashMap<>()).computeIfAbsent(c.dim(), k -> new long[2]);
                found[c.metric().equals("verdicts") ? 0 : 1] += c.value();
            }
        }
        RuleProfileStore profiles = profileStore.getIfAvailable();
        if (profiles != null && settings != null && !rules.isEmpty()) {
            Map<String, long[]> shared = profiles.verdicts(page.actor.clientId(), clock.instant().minus(Duration.ofDays(settings.feedbackDays())));
            rules.values().forEach(byRule -> byRule.forEach((key, own) -> {
                long[] more = shared.get(key);
                if (more != null) {
                    own[0] += more[0];
                    own[1] += more[1];
                }
            }));
        }
        List<Line> lines = new ArrayList<>();
        rules.forEach((project, byRule) -> byRule.forEach((key, v) -> {
            double rate = v[0] == 0 ? 0 : (double) v[1] / v[0];
            if (v[1] > 0) {
                lines.add(new Line(project, key, v[0], v[1], rate, v[0] >= enough && rate > threshold));
            }
        }));
        lines.sort(Comparator.comparing(Line::review).reversed().thenComparing(Comparator.comparingDouble(Line::rate).reversed())
                .thenComparing(Comparator.comparingLong(Line::verdicts).reversed()).thenComparing(Line::key));
        long toReview = lines.stream().filter(Line::review).count();
        long verdicts = rules.values().stream().flatMap(m -> m.values().stream()).mapToLong(v -> v[0]).sum();
        long wrong = rules.values().stream().flatMap(m -> m.values().stream()).mapToLong(v -> v[1]).sum();
        List<Figure> figures = List.of(
                new Figure("rules-review", messages.get("dash.accuracy.review"), page.text(toReview), null, toReview > 0 ? "caution" : null, null),
                new Figure("false-positive-rate", messages.get("dash.accuracy.rate"), verdicts == 0 ? "—" : percent((double) wrong / verdicts), null, null,
                        messages.get("dash.accuracy.rate.note", page.text(wrong), page.text(verdicts))));
        List<List<Cell>> rows = new ArrayList<>();
        for (Line line : lines.subList(0, Math.min(lines.size(), 10))) {
            rows.add(List.of(ruleProfiles ? Cell.link(rule(line.key()), "/console/rule-profile?project=" + line.project()) : Cell.text(rule(line.key())),
                    Cell.text(page.names.get(line.project())), Cell.number(page.text(line.falsePositives()) + "/" + page.text(line.verdicts())),
                    Cell.number(percent(line.rate())),
                    line.review() ? Cell.chip("warning", messages.get("dash.accuracy.state.review")) : Cell.chip("neutral",
                            messages.get("dash.accuracy.state.watch"))));
        }
        Table table = new Table("board-rules", messages.get("dash.accuracy.caption"), List.of(text("dash.col.rule"), text("dash.col.project"),
                number("dash.accuracy.col.wrong"), number("dash.accuracy.col.rate"), text("dash.accuracy.col.state")), rows, messages.get("dash.accuracy.empty"));
        List<List<Cell>> changed = new ArrayList<>();
        for (QueueStore.RuleChange change : queue.ruleChanges(page.actor.clientId(), page.ids, page.actor.accountId(), clock.instant().minus(CHANGE_WINDOW), 10)) {
            changed.add(List.of(Cell.text(rule(change.ruleKey())), Cell.text(page.names.get(change.projectId())),
                    Cell.text(level(change.from()) + " → " + level(change.to())), Cell.number(page.text(change.falsePositives())),
                    Cell.text(ConsoleDates.dateTime(messages, change.at()))));
        }
        return new Accuracy(figures, table, new Table("board-rule-changes", messages.get("dash.accuracy.changes"), List.of(text("dash.col.rule"),
                text("dash.col.project"), text("dash.accuracy.col.level"), number("dash.figure.false_positive"), text("dash.accuracy.col.when")), changed,
                messages.get("dash.accuracy.changes.empty")));
    }

    private String level(String code) {
        return code == null ? "—" : messages.get("dash.level." + code.toLowerCase(Locale.ROOT));
    }

    /** The name of a rule key {@code pack:marketplace:ruleId} in the reader's language, with its marketplace. */
    private String rule(String key) {
        String[] parts = key.split(":", 3);
        if (parts.length < 3) {
            return key;
        }
        String name = messages.getOrDefault("rules.name." + parts[2], parts[2]);
        return "ANY".equals(parts[1]) ? name : name + " (" + ("ETSY".equals(parts[1]) ? "Etsy" : "Amazon") + ")";
    }

    private static String percent(double rate) {
        return NumberFormat.getPercentInstance(LocaleContextHolder.getLocale()).format(rate);
    }

    // ------------------------------------------------------------------ templates

    private Table templates(Page page, List<DashboardReader.Coverage> below) {
        List<List<Cell>> rows = new ArrayList<>();
        for (DashboardReader.Coverage c : below.subList(0, Math.min(below.size(), MAX_TEMPLATES))) {
            String href = c.templateId() == null ? "/console/workspace/accounts?project=" + c.projectId()
                    : "/console/workspace/templates/" + c.templateId() + "/requirements";
            rows.add(List.of(Cell.link(c.accountName(), href), Cell.text(page.names.get(c.projectId())),
                    Cell.number(c.templateId() == null ? "—" : messages.get("dash.template.columns", page.text(c.known()), page.text(c.columns()))),
                    Cell.number(percent(c.columns() == 0 ? 0 : Math.floor(100.0 * c.known() / c.columns()) / 100)),
                    Cell.chip("warning", messages.get(c.templateId() == null ? "dash.template.state.missing" : c.known() < c.columns() ? "dash.template.state.partial"
                            : "dash.template.state.unread"))));
        }
        String caption = below.size() > MAX_TEMPLATES ? messages.get("dash.template.caption.part", MAX_TEMPLATES, below.size()) : messages.get("dash.template.caption");
        return new Table("board-templates", caption, List.of(text("dash.col.account"), text("dash.col.project"),
                number("dash.template.col.columns"), number("dash.template.col.share"), text("dash.accuracy.col.state")), rows, messages.get("dash.empty.rows"));
    }

    // ------------------------------------------------------------------ trend and what blocks

    private List<Chart> charts(Page page) {
        LocalDate monday = store.today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<LocalDate> weeks = new ArrayList<>();
        for (int i = TREND_WEEKS - 1; i >= 0; i--) {
            weeks.add(monday.minusWeeks(i));
        }
        Map<String, Long> values = new HashMap<>();
        reader.weeks(page.actor.clientId(), page.ids, weeks.get(0)).forEach(w -> values.merge(w.metric() + w.week(), w.value(), Long::sum));
        DateTimeFormatter label = DateTimeFormatter.ofPattern("dd/MM");
        List<String> labels = weeks.stream().map(label::format).toList();
        Function<String, List<Long>> series = metric -> weeks.stream().map(w -> values.getOrDefault(metric + w, 0L)).toList();
        List<Chart> charts = new ArrayList<>();
        if (page.review) {
            charts.add(new Chart("board-chart-review", messages.get("dash.trend.review"), ChartModel.line(labels, List.of(
                    new ChartModel.Input(messages.get("dash.figure.sent"), series.apply("sent")),
                    new ChartModel.Input(messages.get("dash.figure.approved"), series.apply("approved")),
                    new ChartModel.Input(messages.get("dash.figure.sent_back"), series.apply("sent_back")))), true));
        }
        charts.addAll(List.of(
                new Chart("board-chart-export", messages.get("dash.trend.export"), ChartModel.columns(labels, List.of(
                        new ChartModel.Input(messages.get("dash.figure.export_sets"), series.apply("export_sets")))), false),
                new Chart("board-chart-risk", messages.get("dash.trend.risk"), ChartModel.line(labels, List.of(
                        new ChartModel.Input(messages.get("dash.trend.risk.new"), series.apply("risk_new")),
                        new ChartModel.Input(messages.get("dash.trend.risk.resolved"), series.apply("risk_resolved")))), true),
                new Chart("board-chart-groups", messages.get("dash.trend.groups"), ChartModel.columns(labels, List.of(
                        new ChartModel.Input(messages.get("dash.figure.groups_resolved"), series.apply("groups_resolved")))), false)));
        return charts;
    }

    private Table topRules(Page page) {
        return top(page, "blocked_rule", "board-top-rules", "dash.top.rules", "dash.col.rule", this::rule);
    }

    private Table topMarks(Page page) {
        return top(page, "blocked_mark", "board-top-marks", "dash.top.marks", "dash.tm.col.mark", Function.identity());
    }

    private Table top(Page page, String metric, String id, String caption, String first, Function<String, String> name) {
        List<List<Cell>> rows = new ArrayList<>();
        for (Project project : page.projects) {
            Map<String, Long> sets = page.counts.stream().filter(c -> c.part() == Part.NOW && c.projectId().equals(project.id()) && c.metric().equals(metric))
                    .collect(Collectors.groupingBy(Count::dim, Collectors.summingLong(Count::value)));
            sets.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).limit(TOP)
                    .forEach(e -> rows.add(List.of(Cell.text(name.apply(e.getKey())), Cell.text(project.name()), Cell.number(page.text(e.getValue())))));
        }
        return new Table(id, messages.get(caption), List.of(new Column(messages.get(first), false), text("dash.col.project"), number("dash.top.col.sets")), rows,
                messages.get("dash.top.empty"));
    }

    /** A waiting time in words: minutes under an hour, hours under two days, then days and hours. */
    String duration(long seconds) {
        long minutes = Math.max(0, seconds) / 60;
        if (minutes < 60) {
            return messages.get("dash.duration.minutes", minutes);
        }
        if (minutes < 48 * 60) {
            return messages.get("dash.duration.hours", minutes / 60);
        }
        return messages.get("dash.duration.days", minutes / (24 * 60), minutes / 60 % 24);
    }
}
