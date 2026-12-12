package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardsEnabled;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    private static final String PATH = "/console/workspace/dashboard";

    private final WorkspaceAccess access;
    private final BoardReadings readings;
    private final ConsoleMessages messages;

    ConsoleBoardController(WorkspaceAccess access, BoardReadings readings, ConsoleMessages messages) {
        this.access = access;
        this.readings = readings;
        this.messages = messages;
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

    private void show(ConsoleUser user, String requested, String daysText, String path, Model model, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Actor actor = access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        BoardReadings.Reading reading = readings.read(actor, requested, daysText)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        int days = reading.days();
        String query = "?project=" + reading.scope() + "&days=" + days;

        model.addAttribute("title", path.endsWith("/report") ? messages.get("dash.report.title") : reading.title());
        model.addAttribute("boardTitle", reading.title());
        model.addAttribute("scopeName", reading.scopeName());
        model.addAttribute("pickerCurrent", reading.scope());
        model.addAttribute("pickerLabel", reading.first());
        model.addAttribute("pickerOptions", reading.options().stream().map(o -> Map.of("value", o.value(), "label", o.label())).toList());
        model.addAttribute("pickerAction", path);
        model.addAttribute("scopeKeep", Map.of("days", String.valueOf(days)));
        List<Map<String, Object>> tabs = new ArrayList<>();
        for (int each : BoardReadings.PERIODS) {
            Map<String, Object> tab = new LinkedHashMap<>();
            tab.put("label", messages.get("dash.period.days", each));
            tab.put("href", path + "?project=" + reading.scope() + "&days=" + each);
            tab.put("count", null);
            tabs.add(tab);
        }
        model.addAttribute("periodTabs", tabs);
        model.addAttribute("periodCurrent", path + query);
        model.addAttribute("days", days);
        model.addAttribute("selfHref", path + query);
        model.addAttribute("boardHref", PATH + query);
        model.addAttribute("reportHref", PATH + "/report" + query);
        model.addAttribute("generatedText", reading.generated());
        model.addAttribute("failed", reading.failed());
        model.addAttribute("board", reading.board());
        model.addAttribute("updatedText", reading.updated());
        model.addAttribute("partialText", reading.partial());
        model.addAttribute("empty", reading.empty());
    }
}
