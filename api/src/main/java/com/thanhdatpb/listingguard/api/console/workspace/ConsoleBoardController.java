package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardRefresher;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardsEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * The boards (ADR-074): "Bảng điều hành" of every project for an OWNER, the board of one project for its lead and for an OWNER who picks it, and the report for a
 * manager, one project or all of them, made to print on A4. A board is of the projects the person leads (an OWNER leads every one): for anyone else, and for a
 * project they do not lead, the address is a 404, so nobody learns that a project exists. Reading only.
 */
@Controller
@RequestMapping("/console/workspace/dashboard")
@DashboardsEnabled
class ConsoleBoardController {

    private static final Logger log = LoggerFactory.getLogger(ConsoleBoardController.class);
    private static final String PATH = "/console/workspace/dashboard";
    /** The periods a board offers, in days; any other value is the middle one. */
    static final List<Integer> PERIODS = List.of(7, 30, 90);

    private final WorkspaceAccess access;
    private final BoardAssembler assembler;
    private final DashboardReader reader;
    private final DashboardRefresher refresher;
    private final ConsoleMessages messages;
    private final Clock clock;

    ConsoleBoardController(WorkspaceAccess access, BoardAssembler assembler, DashboardReader reader, DashboardRefresher refresher, ConsoleMessages messages,
                           Clock clock) {
        this.access = access;
        this.assembler = assembler;
        this.reader = reader;
        this.refresher = refresher;
        this.messages = messages;
        this.clock = clock;
    }

    @GetMapping
    String board(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "project", required = false) String requested,
                 @RequestParam(name = "days", required = false) String days, Model model, HttpServletResponse response) {
        show(user, requested, days, PATH, model, response);
        return "console/workspace-board";
    }

    @GetMapping("/report")
    String report(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "project", required = false) String requested,
                  @RequestParam(name = "days", required = false) String days, Model model, HttpServletResponse response) {
        show(user, requested, days, PATH + "/report", model, response);
        return "console/workspace-board-report";
    }

    private static int period(String text) {
        for (int days : PERIODS) {
            if (String.valueOf(days).equals(text)) {
                return days;
            }
        }
        return 30;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private void show(ConsoleUser user, String requested, String daysText, String path, Model model, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Actor actor = access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        ProjectAccess rules = access.projects();
        List<Project> led = rules.visibleProjects(actor).stream()
                .filter(p -> rules.roleIn(actor, p.id()).filter(role -> role == ProjectRole.LEAD).isPresent()).toList();
        if (led.isEmpty()) {
            throw notFound();
        }
        String asked = requested == null ? "" : requested.strip();
        if (!asked.isEmpty() && !"all".equalsIgnoreCase(asked) && led.stream().noneMatch(p -> p.id().toString().equalsIgnoreCase(asked))) {
            throw notFound();
        }
        // a board opens on everything the person leads unless the address names one project: nothing is remembered, so the menu always opens the whole picture
        UUID selected = asked.isEmpty() || "all".equalsIgnoreCase(asked) ? null : UUID.fromString(asked);
        if (selected == null && led.size() == 1) {
            selected = led.get(0).id();
        }
        UUID one = selected;
        // all of them: the ones that work; a project switched off is read on its own board
        List<Project> shown = one != null ? led.stream().filter(p -> p.id().equals(one)).toList() : led.stream().filter(Project::enabled).toList();
        if (shown.isEmpty()) {
            shown = led;
        }
        boolean portfolio = one == null;
        int days = period(daysText);
        String scopeValue = one == null ? "all" : one.toString();
        String query = "?project=" + scopeValue + "&days=" + days;

        String title = portfolio ? messages.get("dash.title.portfolio") : messages.get("dash.title.project", shown.get(0).name());
        model.addAttribute("title", path.endsWith("/report") ? messages.get("dash.report.title") : title);
        model.addAttribute("boardTitle", title);
        model.addAttribute("scopeName", portfolio ? messages.get("project.scope.all") : shown.get(0).name());
        List<Map<String, String>> options = new ArrayList<>();
        if (led.size() > 1) {
            options.add(option("all", messages.get("project.scope.all")));
            led.forEach(p -> options.add(option(p.id().toString(), p.name())));
        }
        model.addAttribute("pickerCurrent", scopeValue);
        model.addAttribute("pickerLabel", shown.get(0).name());
        model.addAttribute("pickerOptions", options);
        model.addAttribute("pickerAction", path);
        model.addAttribute("scopeKeep", Map.of("days", String.valueOf(days)));
        List<Map<String, Object>> tabs = new ArrayList<>();
        for (int each : PERIODS) {
            Map<String, Object> tab = new LinkedHashMap<>();
            tab.put("label", messages.get("dash.period.days", each));
            tab.put("href", path + "?project=" + scopeValue + "&days=" + each);
            tab.put("count", null);
            tabs.add(tab);
        }
        model.addAttribute("periodTabs", tabs);
        model.addAttribute("periodCurrent", path + query);
        model.addAttribute("days", days);
        model.addAttribute("selfHref", path + query);
        model.addAttribute("boardHref", PATH + query);
        model.addAttribute("reportHref", PATH + "/report" + query);
        model.addAttribute("generatedText", messages.get("dash.report.generated", ConsoleDates.dateTime(messages, clock.instant())));

        model.addAttribute("failed", false);
        model.addAttribute("board", null);
        model.addAttribute("updatedText", null);
        model.addAttribute("partialText", null);
        model.addAttribute("empty", false);
        try {
            List<UUID> ids = shown.stream().map(Project::id).toList();
            DashboardReader.Freshness freshness = reader.freshness(actor.clientId(), ids);
            if (!freshness.complete()) {
                refresher.askAgain(actor.clientId());
                model.addAttribute("partialText", messages.get("dash.partial", freshness.counted(), freshness.accounts()));
            }
            model.addAttribute("updatedText", freshness.oldest() == null ? messages.get("dash.updated.never")
                    : messages.get("dash.updated", ConsoleDates.dateTime(messages, freshness.oldest())));
            model.addAttribute("empty", freshness.accounts() == 0);
            model.addAttribute("board", assembler.board(actor, shown, days, portfolio, freshness.led()));
        } catch (DataAccessException e) {
            // the page says so in a sentence and offers to try again; nothing of the failure reaches the reader, and no value of a statement the log
            log.warn("A board of client {} could not be read ({})", actor.clientId(), e.getClass().getSimpleName());
            model.addAttribute("failed", true);
        }
    }

    private static Map<String, String> option(String value, String label) {
        return Map.of("value", value, "label", label);
    }
}
