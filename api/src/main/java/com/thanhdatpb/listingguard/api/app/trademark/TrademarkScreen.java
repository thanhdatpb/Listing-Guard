package com.thanhdatpb.listingguard.api.app.trademark;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkStore.Entry;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkStore.Line;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Can;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Data;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Empty;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Fix;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Header;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Links;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Mark;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Option;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.ReportResult;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Row;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkView.Tab;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView.Answer;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView.Check;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoChecks;
import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.bulk.BulkExport;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertActions;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertActions.AlertException;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.SubjectKind;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Urgency;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlertsEnabled;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Member;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * What the Trademark screen shows (ADR-086, ADR-084). The alerts of ADR-077 are grouped by mark and sorted in four tabs: "Cần sửa ngay" (an open alert of
 * high risk), "Nên xem" (the open rest), "Đã xử lý" (fixed or accepted lately) and "Báo nhầm" (called a false positive, or asked). Who sees what is decided
 * here: a lead (an owner leads every project) the alerts of the project, a seller those of their own listings, anybody else nothing. A mark is never
 * called safe: with no catalog the screen says there is no trademark data.
 */
@Service
@ProjectAlertsEnabled
public class TrademarkScreen {

    static final String NOW = "NOW";
    static final String WATCH = "WATCH";
    static final String HANDLED = "HANDLED";
    static final String REPORTED = "REPORTED";
    static final List<String> TABS = List.of(NOW, WATCH, HANDLED, REPORTED);
    static final int MAX_MARKS = 20;
    static final int MAX_ROWS = 10;
    static final int MAX_REPORT = 200;
    /** A mark granted this lately is "vừa được cấp". */
    static final int RECENT_DAYS = 30;
    static final int MAX_SHEET = 5_000;
    private static final Pattern TRAILING_NUMBER = Pattern.compile("([0-9]+)$");

    private final TrademarkStore store;
    private final AuditStore audits;
    private final AlertActions actions;
    private final WorkspaceAccess access;
    private final ObjectProvider<QueueService> queue;
    private final ObjectProvider<ProjectStore> people;
    private final TrademarkCatalogRuntime catalog;
    private final ConsoleAccountRoles accounts;
    private final ConsoleMessages messages;
    private final Environment environment;
    private final Clock clock;
    private final ObjectProvider<UsptoChecks> uspto;

    public TrademarkScreen(TrademarkStore store, AuditStore audits, AlertActions actions, WorkspaceAccess access, ObjectProvider<QueueService> queue,
                           ObjectProvider<ProjectStore> people, TrademarkCatalogRuntime catalog, ConsoleAccountRoles accounts, ConsoleMessages messages,
                           Environment environment, Clock clock, ObjectProvider<UsptoChecks> uspto) {
        this.store = store;
        this.audits = audits;
        this.actions = actions;
        this.access = access;
        this.queue = queue;
        this.people = people;
        this.catalog = catalog;
        this.accounts = accounts;
        this.messages = messages;
        this.environment = environment;
        this.clock = clock;
        this.uspto = uspto;
    }

    /** What a reader may see: the projects of a lead or a seller in the scope they chose. Anybody else is shown nothing. */
    private Map<UUID, ProjectRole> visible(Viewer viewer, String project) {
        Set<UUID> scope = access.scope(viewer.actor(), project).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)).effective();
        Map<UUID, ProjectRole> roles = new LinkedHashMap<>();
        for (Viewer.Membership membership : viewer.projects()) {
            if (membership.enabled() && scope.contains(membership.id()) && (membership.role() == ProjectRole.LEAD || membership.role() == ProjectRole.SELLER
                    || investigates(viewer, membership.id()))) {
                roles.put(membership.id(), membership.role());
            }
        }
        if (roles.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return roles;
    }

    private boolean investigates(Viewer viewer, UUID projectId) {
        return viewer.trademarkReviewer() && access.projects().can(viewer.actor(), Operation.INVESTIGATE_TRADEMARK, projectId, null);
    }

    private static boolean sees(Viewer viewer, Map<UUID, ProjectRole> roles, Line line) {
        ProjectRole role = roles.get(line.projectId());
        return role == ProjectRole.LEAD || role == ProjectRole.REVIEWER && viewer.trademarkReviewer()
                || role == ProjectRole.SELLER && viewer.accountId().equals(line.ownerId());
    }

    // ------------------------------------------------------------------ the tabs

    private static boolean open(Line line) {
        return line.status().open();
    }

    private static List<String> tabsOf(Line line) {
        return switch (line.status()) {
            case FIXED, ACCEPTED -> List.of(HANDLED);
            case FALSE_POSITIVE -> List.of(REPORTED);
            case NEW, IN_PROGRESS -> {
                String tab = line.level().weight() >= 3 && line.urgency() == Urgency.FIX_NOW ? NOW : WATCH;
                yield line.asked() ? List.of(tab, REPORTED) : List.of(tab);
            }
        };
    }

    private static String groupId(Line line) {
        return line.projectId() + "|" + line.kind().name() + "|" + line.subject();
    }

    private static final class Loaded {
        final Actor actor;
        final Map<UUID, ProjectRole> roles;
        final Map<String, Map<String, List<Line>>> tabs = new LinkedHashMap<>();

        Loaded(Actor actor, Map<UUID, ProjectRole> roles) {
            this.actor = actor;
            this.roles = roles;
            TABS.forEach(tab -> tabs.put(tab, new LinkedHashMap<>()));
        }
    }

    private Loaded load(Viewer viewer, String project, Instant now) {
        Map<UUID, ProjectRole> roles = visible(viewer, project);
        Loaded loaded = new Loaded(viewer.actor(), roles);
        for (Line line : store.alerts(viewer.clientId(), roles.keySet(), now)) {
            if (sees(viewer, roles, line)) {
                for (String tab : tabsOf(line)) {
                    loaded.tabs.get(tab).computeIfAbsent(groupId(line), id -> new ArrayList<>()).add(line);
                }
            }
        }
        return loaded;
    }

    /** How near the marketplace a listing is: on sale (4), exported, approved or ready, waiting for a review, a draft (0). */
    private static int exposure(String status) {
        return switch (status == null ? "DRAFT" : status) {
            case "LIVE" -> 4;
            case "EXPORTED" -> 3;
            case "APPROVED", "READY_TO_EXPORT" -> 2;
            case "IN_REVIEW" -> 1;
            default -> 0;
        };
    }

    private static boolean live(Line line) {
        return "LIVE".equals(line.listingStatus());
    }

    private static Comparator<Line> byExposure() {
        return Comparator.comparingInt((Line line) -> exposure(line.listingStatus())).reversed().thenComparing(Line::sku, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Line::id);
    }

    private static String selected(String requested) {
        String upper = requested == null ? "" : requested.toUpperCase(Locale.ROOT);
        return TABS.contains(upper) ? upper : NOW;
    }

    // ------------------------------------------------------------------ the page

    public Data of(Viewer viewer, String project, String requestedTab) {
        return of(viewer, project, requestedTab, null);
    }

    public Data of(Viewer viewer, String project, String requestedTab, String query) {
        Instant now = clock.instant();
        Loaded loaded = load(viewer, project, now);
        String search = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        if (!search.isEmpty()) {
            loaded.tabs.values().forEach(groups -> {
                groups.values().forEach(lines -> lines.removeIf(line -> !matches(line, search)));
                groups.values().removeIf(List::isEmpty);
            });
        }
        String tab = selected(requestedTab);
        Locale locale = viewer.locale();
        List<Tab> tabs = TABS.stream().map(code -> new Tab(code, messages.get(locale, "app.trademark.tab." + code.toLowerCase(Locale.ROOT)),
                loaded.tabs.get(code).size())).toList();
        Map<String, List<Line>> groups = loaded.tabs.get(tab);
        List<Map.Entry<String, List<Line>>> ordered = groups.entrySet().stream().sorted(order(tab)).toList();
        List<List<Line>> shown = ordered.stream().limit(MAX_MARKS).map(Map.Entry::getValue).toList();
        Map<String, Entry> entries = entries(shown.stream().flatMap(List::stream).toList());
        UsptoChecks checks = uspto.getIfAvailable();
        Map<String, Check> filings = checks == null ? Map.of() : checks.of(shown.stream().map(lines -> serialOf(lines.get(0), entries)).toList());
        boolean lead = loaded.roles.containsValue(ProjectRole.LEAD);
        Map<UUID, String> emails = lead ? accounts.emails(viewer.clientId()) : Map.of();
        Map<UUID, List<Option>> assignable = new LinkedHashMap<>();
        List<Mark> marks = new ArrayList<>();
        for (List<Line> lines : shown) {
            marks.add(mark(viewer, loaded, tab, lines, entries, filings, emails, assignable, now));
        }
        boolean ready = catalog.ready() || catalog.demoStatus(viewer.clientId()).isPresent();
        LocalDate date = store.servedDate(catalog.operationsView(viewer.clientId()).servingId());
        var own = loaded.roles.entrySet().stream().filter(e -> e.getValue() == ProjectRole.SELLER).map(Map.Entry::getKey).toList();
        var counts = store.counts(viewer.clientId(), loaded.roles.keySet(), own, viewer.accountId());
        long liveListings = counts.live();
        String dataDate = date == null ? null : day(date);
        Header header = new Header(subline(locale, dataDate, liveListings), dataDate, liveListings,
                !viewer.trademarkReviewer() && audits.emailEnabled(viewer.clientId(), viewer.accountId()));
        Empty empty = !marks.isEmpty() ? null : NOW.equals(tab) && liveListings == 0
                ? new Empty("NO_LIVE", messages.get(locale, "app.trademark.no.live"), messages.get(locale, "app.trademark.draft.detail"),
                        new Coded("/app/listings?tab=DRAFT" + (project == null || project.isBlank() ? "" : "&project=" + project),
                                messages.get(locale, "app.trademark.drafts", counts.drafts())))
                : !ready
                ? new Empty("NO_CATALOG", messages.get(locale, "app.trademark.nocatalog"), messages.get(locale, "app.trademark.nocatalog.detail"),
                        ScreenAccess.administers(viewer) ? new Coded("/app/admin/trademark-data", messages.get(locale, "app.trademark.nocatalog.action")) : null)
                : new Empty("TAB", messages.get(locale, "app.trademark.empty." + tab.toLowerCase(Locale.ROOT)), messages.get(locale, "app.trademark.empty.detail"), null);
        return new Data(project == null || project.isBlank() ? "all" : project, tab, header, ready, tabs, marks, Math.max(0, ordered.size() - MAX_MARKS), empty,
                new Can(lead, !viewer.trademarkReviewer()), new Links("/app-api/trademark/export", "/app-api/listings/assign", "/app-api/trademark/report", "/app-api/trademark/email"));
    }

    /** The catalog entries behind these alerts, in the versions they were made from. */
    private Map<String, Entry> entries(List<Line> lines) {
        Set<String> versions = new LinkedHashSet<>();
        Set<String> norms = new LinkedHashSet<>();
        for (Line line : lines) {
            if (line.kind() == SubjectKind.CATALOG && line.catalogVersion() != null) {
                versions.add(line.catalogVersion());
                norms.add(line.subject());
            }
        }
        return TrademarkStore.byKey(store.entries(versions, norms));
    }

    private static Entry entryOf(Line line, Map<String, Entry> entries) {
        return line.kind() == SubjectKind.CATALOG && line.catalogVersion() != null ? entries.get(line.catalogVersion() + "|" + line.subject()) : null;
    }

    private static String serialOf(Entry entry) {
        return entry == null || entry.sourceId() == null ? null : entry.sourceId().substring("uspto:".length());
    }

    /** The USPTO serial number of the mark an alert is about: that of its catalog entry, or the one its watchlist entry was given. Null when it has none. */
    private static String serialOf(Line line, Map<String, Entry> entries) {
        return line.kind() == SubjectKind.WATCHLIST ? line.watchlistSerial() : serialOf(entryOf(line, entries));
    }

    private static boolean matches(Line line, String search) {
        return java.util.stream.Stream.of(labelOf(line), line.sku(), line.title())
                .filter(java.util.Objects::nonNull).anyMatch(value -> value.toLowerCase(Locale.ROOT).contains(search));
    }

    private String subline(Locale locale, String dataDate, long live) {
        StringBuilder text = new StringBuilder(messages.get(locale, "app.trademark.sub.base"));
        if (dataDate != null) {
            text.append(" · ").append(messages.get(locale, "app.trademark.sub.date", dataDate));
        }
        return text.append(" · ").append(messages.get(locale, "app.trademark.sub.live", live)).toString();
    }

    /** On sale first, then the most severe, the most rows, and the name; the closed tabs by the latest. */
    private static Comparator<Map.Entry<String, List<Line>>> order(String tab) {
        if (tab.equals(HANDLED) || tab.equals(REPORTED)) {
            return Comparator.comparing((Map.Entry<String, List<Line>> entry) -> entry.getValue().stream().map(line -> line.resolvedAt() == null
                    ? line.openedAt() : line.resolvedAt()).max(Comparator.naturalOrder()).orElse(Instant.EPOCH)).reversed().thenComparing(Map.Entry::getKey);
        }
        return Comparator.comparing((Map.Entry<String, List<Line>> entry) -> entry.getValue().stream().anyMatch(TrademarkScreen::live) ? 0 : 1)
                .thenComparing(entry -> -entry.getValue().stream().mapToInt(line -> line.level().weight()).max().orElse(0))
                .thenComparing(entry -> -entry.getValue().size())
                .thenComparing(entry -> entry.getValue().get(0).markLabel() == null ? "" : entry.getValue().get(0).markLabel().toLowerCase(Locale.ROOT))
                .thenComparing(Map.Entry::getKey);
    }

    private Mark mark(Viewer viewer, Loaded loaded, String tab, List<Line> lines, Map<String, Entry> entries, Map<String, Check> filings,
                      Map<UUID, String> emails, Map<UUID, List<Option>> assignable, Instant now) {
        Locale locale = viewer.locale();
        Line first = lines.get(0);
        ProjectRole role = loaded.roles.get(first.projectId());
        boolean lead = role == ProjectRole.LEAD;
        String kind = first.kind() == SubjectKind.WATCHLIST ? "WATCHLIST"
                : first.markStatusDate() != null && !first.markStatusDate().isBefore(LocalDate.ofInstant(now, messages.zone()).minusDays(RECENT_DAYS))
                        ? "GRANTED" : "CATALOG";
        String label = labelOf(first);
        List<Line> sorted = lines.stream().sorted(byExposure()).toList();
        int listings = (int) sorted.stream().map(Line::rootId).distinct().count();
        int best = sorted.stream().mapToInt(line -> exposure(line.listingStatus())).max().orElse(0);
        String title = messages.get(locale, "app.trademark.title", label, messages.get(locale, "app.trademark.kind." + kind.toLowerCase(Locale.ROOT)),
                lines.size(), listings, messages.get(locale, "app.trademark.exposure." + best));
        String filing = serialOf(first, entries);
        Entry entry = entryOf(first, entries);
        String serial = serialOf(entry);
        String url = serial == null ? null : "https://tsdr.uspto.gov/#caseNumber=" + serial + "&caseSearchType=US_APPLICATION&caseType=DEFAULT&searchType=statusSearch";
        boolean openTab = tab.equals(NOW) || tab.equals(WATCH);
        List<Line> openLines = sorted.stream().filter(TrademarkScreen::open).toList();
        Fix fix = openTab ? fix(locale, loaded, first, role, openLines.size()) : null;
        List<UUID> reportable = openLines.stream().filter(line -> !line.asked()).map(Line::id).limit(MAX_REPORT).toList();
        List<Row> rows = sorted.stream().limit(MAX_ROWS).map(line -> row(locale, line, lead, emails)).toList();
        List<Option> assignees = lead && queue.getIfAvailable() != null && queue.getObject().mayAssign(loaded.actor, first.projectId())
                ? assignable.computeIfAbsent(first.projectId(), project -> members(viewer, project)) : List.of();
        return new Mark(groupId(first), first.projectId(), first.projectName(), label, kind, title, detail(locale, kind, entry, first.markStatusDate(), serial), url,
                lines.size(), listings, best == 4, rows, Math.max(0, sorted.size() - MAX_ROWS), fix, reportable, openTab && !reportable.isEmpty(), assignees,
                filing == null ? null : filings.get(filing));
    }

    private static String labelOf(Line line) {
        return line.markLabel() == null || line.markLabel().isBlank() ? line.subject() : line.markLabel();
    }

    /** A day of the catalog written as the console writes dates: the console formats stored times, so the day is taken at the start of its day in the console zone. */
    private String day(LocalDate day) {
        return messages.date(day.atStartOfDay(messages.zone()).toInstant());
    }

    private String detail(Locale locale, String kind, Entry entry, LocalDate granted, String serial) {
        List<String> parts = new ArrayList<>();
        if (kind.equals("WATCHLIST")) {
            parts.add(messages.get(locale, "app.trademark.detail.watchlist"));
        } else {
            if (entry != null && !entry.classes().isEmpty()) {
                parts.add(messages.get(locale, "app.trademark.detail.class", entry.classes().stream().map(String::valueOf).collect(Collectors.joining(", "))));
            }
            if (granted != null) {
                parts.add(messages.get(locale, "app.trademark.detail.granted", day(granted)));
            }
            if (serial != null) {
                parts.add(messages.get(locale, "app.trademark.detail.serial", serial));
            }
        }
        return parts.isEmpty() ? null : String.join(" · ", parts);
    }

    /** The preview of the bulk fix of ADR-073 for this mark, when the viewer may fix: a lead anywhere in the project, a seller among their own listings. */
    private Fix fix(Locale locale, Loaded loaded, Line first, ProjectRole role, int rows) {
        QueueService work = queue.getIfAvailable();
        boolean own = role != ProjectRole.LEAD;
        if (work == null || rows == 0 || !work.mayFix(loaded.actor, first.projectId(), own)) {
            return null;
        }
        String key = first.watchlistEntry() != null ? "W:" + first.watchlistEntry() : "C:" + labelOf(first).toLowerCase(Locale.ROOT);
        String href = "/app/listings/bulk-fix?project=" + first.projectId() + "&kind=MARK&key=" + URLEncoder.encode(key, StandardCharsets.UTF_8)
                + "&scope=" + (own ? "mine" : "all");
        return new Fix(messages.get(locale, "app.trademark.fix", rows), href, href.replace("/app/listings/bulk-fix?", "/app/listings/bulk-fix/impact?"), rows);
    }

    private List<Option> members(Viewer viewer, UUID project) {
        ProjectStore projects = people.getIfAvailable();
        if (projects == null) {
            return List.of();
        }
        return projects.members(viewer.clientId(), project).stream().filter(member -> member.canOwnListings())
                .map((Member member) -> new Option(member.accountId().toString(), member.email())).toList();
    }

    private Row row(Locale locale, Line line, boolean lead, Map<UUID, String> emails) {
        String place = place(locale, line.field());
        String status = line.listingStatus() == null ? "DRAFT" : line.listingStatus();
        boolean image = isImage(line.field());
        String note = switch (line.status()) {
            case FIXED -> messages.get(locale, line.note() != null && line.note().startsWith("mark_ended") ? "app.trademark.closed.ended" : "app.trademark.closed.fixed");
            case ACCEPTED -> messages.get(locale, "app.trademark.closed.accepted");
            case FALSE_POSITIVE -> messages.get(locale, "app.trademark.closed.rejected");
            default -> null;
        };
        return new Row(line.id(), line.listingId(), line.sku(), line.title(), place, image, new Coded(status,
                messages.get(locale, "workspace.status." + status.toLowerCase(Locale.ROOT))), live(line), messages.get(locale, "app.trademark.hint", labelOf(line), place),
                lead && line.ownerId() != null ? emails.get(line.ownerId()) : null, lead ? line.ownerId() : null, line.rootId(),
                AppWebRoutes.LISTINGS.path() + "/" + line.rootId(), line.asked(), open(line) && !line.asked(), note);
    }

    private static boolean isImage(String field) {
        return field != null && field.toLowerCase(Locale.ROOT).matches("(image|asset|ocr).*");
    }

    /** Where the words are: the name of the field of the listing in the reader's language; a picture says so. */
    private String place(Locale locale, String field) {
        String name = field == null ? "" : field.toLowerCase(Locale.ROOT);
        String key = isImage(field) ? "image" : name.contains("title") || name.contains("name") ? "title"
                : name.contains("bullet") || name.contains("feature") ? "bullet" : name.contains("description") ? "description"
                : name.contains("keyword") || name.contains("tag") || name.contains("search") ? "keywords" : null;
        if (key == null) {
            return field == null || field.isBlank() ? messages.get(locale, "app.trademark.place.other") : field;
        }
        String base = messages.get(locale, "app.trademark.place." + key);
        Matcher number = TRAILING_NUMBER.matcher(name);
        return key.equals("bullet") && number.find() ? base + " " + number.group(1) : base;
    }

    // ------------------------------------------------------------------ the sheet

    /** The rows of one mark (or of every mark of the tab) as text to paste into a Sheet or to download; a cell that could run as a formula is defused. */
    public String sheet(Viewer viewer, String project, String tab, String markId, boolean csv) {
        Loaded loaded = load(viewer, project, clock.instant());
        String chosen = selected(tab);
        Locale locale = viewer.locale();
        boolean lead = loaded.roles.containsValue(ProjectRole.LEAD);
        Map<UUID, String> emails = lead ? accounts.emails(viewer.clientId()) : Map.of();
        List<String> head = new ArrayList<>(List.of(messages.get(locale, "app.trademark.col.mark"), messages.get(locale, "app.trademark.col.sku"),
                messages.get(locale, "app.trademark.col.place"), messages.get(locale, "app.trademark.col.status"), messages.get(locale, "app.trademark.col.hint")));
        if (lead) {
            head.add(messages.get(locale, "app.trademark.col.owner"));
        }
        StringBuilder out = new StringBuilder();
        line(out, csv, head);
        int written = 0;
        for (Map.Entry<String, List<Line>> group : loaded.tabs.get(chosen).entrySet().stream().sorted(order(chosen)).toList()) {
            if (markId != null && !markId.isBlank() && !group.getKey().equals(markId)) {
                continue;
            }
            for (Line item : group.getValue().stream().sorted(byExposure()).toList()) {
                if (written++ >= MAX_SHEET) {
                    return out.toString();
                }
                String label = labelOf(item);
                String place = place(locale, item.field());
                String status = messages.get(locale, "workspace.status." + (item.listingStatus() == null ? "draft" : item.listingStatus().toLowerCase(Locale.ROOT)));
                List<String> cells = new ArrayList<>(List.of(label, item.sku(), place, status, messages.get(locale, "app.trademark.hint", label, place)));
                if (lead) {
                    cells.add(item.ownerId() == null ? "" : emails.getOrDefault(item.ownerId(), ""));
                }
                line(out, csv, cells);
            }
        }
        return out.toString();
    }

    private static void line(StringBuilder out, boolean csv, List<String> cells) {
        out.append(cells.stream().map(cell -> {
            String safe = BulkExport.defuse(BulkExport.oneLine(cell == null ? "" : cell));
            return csv ? BulkExport.cell(safe) : safe.replace('\t', ' ');
        }).collect(Collectors.joining(csv ? "," : "\t"))).append(csv ? "\r\n" : "\n");
    }

    // ------------------------------------------------------------------ what a reader may do

    /**
     * Asks that these alerts be called false positives, with a short reason (ADR-077 §6: the alert stays, shown and sent, until a lead answers).
     *
     * @throws AlertException {@code reason} when the reason is empty or too long
     */
    public ReportResult report(Viewer viewer, List<UUID> ids, String reason) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_REPORT || ids.contains(null)) {
            throw new AlertException("reason");
        }
        int asked = 0;
        int refused = 0;
        // only an alert the reader may see is the reader's to report: a seller's own listings, a lead's whole project
        Set<UUID> visible = new HashSet<>();
        load(viewer, null, clock.instant()).tabs.values().forEach(groups -> groups.values().forEach(lines -> lines.forEach(line -> visible.add(line.id()))));
        for (UUID id : ids.stream().distinct().toList()) {
            if (!visible.contains(id)) {
                refused++;
                continue;
            }
            try {
                actions.ask(viewer.actor(), id, reason);
                asked++;
            } catch (AlertException e) {
                if ("reason".equals(e.code())) {
                    throw e;
                }
                refused++;
            }
        }
        return new ReportResult(asked, refused);
    }

    /** Asks the USPTO again about the filing of a mark (ADR-113); empty when that is off, or no alert the reader sees is about this serial number. */
    public Optional<Answer> askUspto(Viewer viewer, String serial) {
        UsptoChecks checks = uspto.getIfAvailable();
        if (checks == null || !TsdrRecheck.isSerial(serial)) {
            return Optional.empty();
        }
        List<Line> lines = load(viewer, null, clock.instant()).tabs.values().stream().flatMap(groups -> groups.values().stream()).flatMap(List::stream).toList();
        Map<String, Entry> entries = entries(lines);
        return lines.stream().anyMatch(line -> serial.equals(serialOf(line, entries))) ? Optional.of(checks.ask(viewer, serial)) : Optional.empty();
    }

    /** The reader's own switch of the e-mail of 08:00. */
    public void email(Viewer viewer, boolean enabled) {
        audits.setEmailEnabled(viewer.clientId(), viewer.accountId(), enabled);
    }

    /** The number on the menu: the marks that need fixing now. */
    public int fixNowCount(Viewer viewer) {
        List<UUID> leading = new ArrayList<>();
        List<UUID> selling = new ArrayList<>();
        viewer.projects().stream().filter(Viewer.Membership::enabled).forEach(project -> {
            if (project.role() == ProjectRole.LEAD || investigates(viewer, project.id())) {
                leading.add(project.id());
            } else if (project.role() == ProjectRole.SELLER) {
                selling.add(project.id());
            }
        });
        return store.nowMarks(viewer.clientId(), leading, selling, viewer.accountId());
    }
}
