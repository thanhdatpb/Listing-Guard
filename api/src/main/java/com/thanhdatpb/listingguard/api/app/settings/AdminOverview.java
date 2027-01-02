package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Check;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Part;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Register;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Running;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.State;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Page;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.llm.CustomLlmProperties;
import com.thanhdatpb.listingguard.api.llm.LlmDiagnostics;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Table;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * "Quản trị · Tổng quan" (ADR-126): what waits for an OWNER or an ADMIN, how good the check is ({@link AdminQuality}, ADR-132) and what the system checks now
 * ({@link AdminChecks}). All are read when the page opens; opening it starts and stores nothing.
 */
@Service
@AppNavEnabled
@ProjectsEnabled
public class AdminOverview {

    /** From this age the trademark data waits for somebody. Its source is built once a month and is up to a month behind, so two weeks more is a missed update. */
    static final int OLD_DATA_DAYS = 45;
    /** How many selling accounts are named before the rest is only counted. */
    private static final int NAMED = 3;
    private static final Set<String> NUMBER_COLUMNS = Set.of("ok", "failed", "timeouts", "fallback", "anomalies", "median");

    private final ScreenAccess screens;
    private final AdminMenu menu;
    private final AdminChecks checks;
    private final ProjectStore projects;
    private final WorkspaceAccounts accounts;
    private final ConsoleMessages messages;
    private final Clock clock;
    private final ObjectProvider<AdminQuality> quality;
    private final CustomLlmProperties custom;
    private final LlmDiagnostics ai;

    AdminOverview(ScreenAccess screens, AdminMenu menu, AdminChecks checks, ProjectStore projects, WorkspaceAccounts accounts, ConsoleMessages messages, Clock clock,
                  ObjectProvider<AdminQuality> quality, CustomLlmProperties custom, LlmDiagnostics ai) {
        this.ai = ai;
        this.custom = custom;
        this.quality = quality;
        this.screens = screens;
        this.menu = menu;
        this.checks = checks;
        this.projects = projects;
        this.accounts = accounts;
        this.messages = messages;
        this.clock = clock;
    }

    /** Empty: this person may not open the page. */
    public Optional<Page> page(Viewer viewer) {
        if (!screens.open(viewer, ScreenId.ADMIN_HOME)) {
            return Optional.empty();
        }
        Running now = checks.read(viewer);
        List<Block> blocks = new ArrayList<>(List.of(waiting(viewer.clientId(), now)));
        AdminQuality figures = quality.getIfAvailable();
        if (figures != null) {
            figures.block(viewer).ifPresent(blocks::add);
        }
        blocks.add(checked(AdminChecks.of(now)));
        ai.report(viewer.clientId()).ifPresent(report -> blocks.add(routes(viewer, report)));
        if (custom.enabled()) {
            blocks.add(Block.of("custom-ai", messages.get("admin.ai.custom"),
                    messages.get("admin.ai.custom." + custom.readiness().name().toLowerCase(Locale.ROOT))));
        }
        return Optional.of(new Page(messages.get("admin.nav.home"), messages.get("admin.home.intro"), menu.tabs(viewer, ScreenId.ADMIN_HOME), null, List.of(),
                List.of(), blocks));
    }

    // ------------------------------------------------------------------ what waits

    private Block waiting(UUID clientId, Running now) {
        List<Figure> figures = new ArrayList<>();
        int people = projects.withoutProject(clientId);
        if (people > 0) {
            figures.add(waits("people", String.valueOf(people), AdminPeople.PAGE + "?show=" + AdminPeople.WITHOUT, messages.get("admin.waiting.people.note")));
        }
        if (now.plan()) {
            data(now.register()).ifPresent(figures::add);
        }
        List<String> bare = accounts.withoutTemplate(clientId);
        if (!bare.isEmpty()) {
            String names = String.join(", ", bare.subList(0, Math.min(NAMED, bare.size())));
            figures.add(waits("accounts", String.valueOf(bare.size()), "/app/projects/accounts",
                    bare.size() > NAMED ? messages.get("admin.waiting.accounts.more", names, bare.size() - NAMED) : names));
        }
        return Block.of("waiting", messages.get("admin.waiting.title"), figures.isEmpty() ? messages.get("admin.waiting.none") : null).figures(figures);
    }

    /** The trademark data, when it cannot be used or is old. An installation without any and the demo of a client have nobody who keeps it. */
    private Optional<Figure> data(Register register) {
        if (!register.kept()) {
            return Optional.empty();
        }
        String page = "/app/admin/trademark-data";
        if (register.part() != Part.READY) {
            return Optional.of(waits("data", messages.get("admin.waiting.data.none"), page, messages.get("admin.waiting.data.none.note")));
        }
        long days = register.day() == null ? 0 : ChronoUnit.DAYS.between(register.day(), LocalDate.now(clock.withZone(ZoneOffset.UTC)));
        return days < OLD_DATA_DAYS ? Optional.empty() : Optional.of(waits("data", messages.get("admin.waiting.data.days", days), page,
                messages.get("admin.waiting.data.days.note", day(register.day()))));
    }

    private Figure waits(String code, String value, String href, String note) {
        return new Figure(code, messages.get("admin.waiting." + code), value, href, "caution", note);
    }

    // ------------------------------------------------------------------ what is checked

    private Block checked(List<Check> rows) {
        List<List<Cell>> cells = rows.stream().map(check -> List.of(Cell.text(messages.get(check.name())), Cell.chip(kind(check.state()),
                messages.get("admin.checks.state." + check.state().name().toLowerCase(Locale.ROOT))),
                Cell.text(check.day() == null ? messages.get(check.sentence()) : messages.get(check.sentence(), day(check.day()))))).toList();
        String title = messages.get("admin.checks.title");
        return Block.of("checks", title, messages.get("admin.checks.summary", count(rows, State.ON), count(rows, State.OFF), count(rows, State.FAILING)))
                .tables(List.of(new Table("checks", title, List.of(new Column(messages.get("admin.checks.column.check"), false),
                        new Column(messages.get("admin.checks.column.state"), false), new Column(messages.get("admin.checks.column.meaning"), false)), cells, null)));
    }

    private static String kind(State state) {
        return switch (state) {
            case FAILING -> "danger";
            case ON -> "success";
            case OFF -> "neutral";
        };
    }

    private static long count(List<Check> rows, State state) {
        return rows.stream().filter(check -> check.state() == state).count();
    }

    // ------------------------------------------------------------------ AI routes and use (AI-INT04)

    private Block routes(Viewer viewer, LlmDiagnostics.Report report) {
        List<Figure> figures = new ArrayList<>();
        figures.add(Figure.of("ai-requests", messages.get("admin.ai.requests"), report.requests() + " / " + report.requestLimit()));
        if (report.tokenLimit() != null) {
            figures.add(Figure.of("ai-tokens", messages.get("admin.ai.tokens"), report.tokens() + " / " + report.tokenLimit()));
        }
        List<List<Cell>> configured = report.routes().stream().map(route -> List.of(Cell.text(route.id()), Cell.text(route.model()),
                Cell.chip(switch (route.state()) {
                    case AVAILABLE -> "success";
                    case COOLING -> "warning";
                    case BLOCKED, NO_KEY, OFF -> "neutral";
                }, messages.get("admin.ai.state." + route.state().name().toLowerCase(Locale.ROOT))))).toList();
        var time = DateTimeFormatter.ofPattern(messages.get("format.datetime"), viewer.locale()).withZone(viewer.zone());
        List<List<Cell>> used = report.usage().stream().map(use -> List.of(Cell.text(use.provider()), Cell.text(use.model()),
                number(use.ok()), number(use.failed()), number(use.timeouts()), number(use.fallbacks()), number(use.anomalies()),
                use.medianMillis() == null ? Cell.text("–") : number(use.medianMillis()),
                Cell.text(use.lastSuccess() == null ? "–" : time.format(use.lastSuccess())))).toList();
        String routes = messages.get("admin.ai.routes");
        String usage = messages.get("admin.ai.usage");
        return Block.of("ai", messages.get("admin.ai.title"), messages.get(report.managed() ? "admin.ai.summary" : "admin.ai.unmanaged"))
                .figures(figures)
                .tables(List.of(
                        new Table("ai-routes", routes, columns("provider", "model", "state"), configured, null),
                        new Table("ai-usage", usage, columns("provider", "model", "ok", "failed", "timeouts", "fallback", "anomalies",
                                "median", "last"), used, messages.get("admin.ai.usage.none"))));
    }

    private List<Column> columns(String... names) {
        return Stream.of(names).map(name -> new Column(messages.get("admin.ai.column." + name), NUMBER_COLUMNS.contains(name))).toList();
    }

    private static Cell number(long value) {
        return new Cell(String.valueOf(value), null, true, null);
    }

    private String day(LocalDate day) {
        return DateTimeFormatter.ofPattern(messages.get("format.date"), org.springframework.context.i18n.LocaleContextHolder.getLocale()).format(day);
    }
}
