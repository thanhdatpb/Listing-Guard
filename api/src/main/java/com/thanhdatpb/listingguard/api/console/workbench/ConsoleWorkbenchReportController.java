package com.thanhdatpb.listingguard.api.console.workbench;

import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchReports;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.workbench.WorkbenchEnabled;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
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
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * "False positive" in the Workbench and the answer to it (ADR-081 §2.5). What it does is {@link WorkbenchReports}'s; htmx gets one status line and the controls
 * of the findings that changed, so typed text stays. Without a script the answer is the page of the listing with the line on it.
 */
@Controller
@RequestMapping("/console/workbench/feedback/false-positive")
@WorkbenchEnabled
public class ConsoleWorkbenchReportController {

    private static final String REPORTED = "console/workbench/switch-oob :: reported";

    private final WorkbenchReports reports;
    private final ConsoleMessages messages;

    public ConsoleWorkbenchReportController(WorkbenchReports reports, ConsoleMessages messages) {
        this.reports = reports;
        this.messages = messages;
    }

    @PostMapping
    public String report(@AuthenticationPrincipal ConsoleUser user, @RequestParam("listing") UUID listing, @RequestParam("pack") String pack,
                         @RequestParam("position") int position, @RequestParam("audit") String audit, @RequestParam(name = "reason", defaultValue = "") String reason,
                         @RequestHeader(name = "HX-Request", required = false) String htmx, Model model, RedirectAttributes redirect, HttpServletResponse response) {
        return answer(listing, () -> reports.report(user, listing, pack, position, audit, reason), htmx, model, redirect, response);
    }

    @PostMapping("/{alertId}/confirm")
    public String confirm(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID alertId, @RequestParam("listing") UUID listing,
                          @RequestHeader(name = "HX-Request", required = false) String htmx, Model model, RedirectAttributes redirect, HttpServletResponse response) {
        return answer(listing, () -> reports.decide(user, listing, alertId, true), htmx, model, redirect, response);
    }

    @PostMapping("/{alertId}/reject")
    public String reject(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID alertId, @RequestParam("listing") UUID listing,
                         @RequestHeader(name = "HX-Request", required = false) String htmx, Model model, RedirectAttributes redirect, HttpServletResponse response) {
        return answer(listing, () -> reports.decide(user, listing, alertId, false), htmx, model, redirect, response);
    }

    private String answer(UUID listing, Supplier<WorkbenchReports.Outcome> action, String htmx, Model model, RedirectAttributes redirect,
                          HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        String status;
        List<?> controls = List.of();
        HttpStatus code = HttpStatus.OK;
        try {
            WorkbenchReports.Outcome outcome = action.get();
            status = outcome.done().label();
            controls = outcome.controls();
        } catch (WorkbenchReports.Refused e) {
            code = e.why() == WorkbenchReports.Why.REASON ? HttpStatus.UNPROCESSABLE_CONTENT : HttpStatus.CONFLICT;
            status = switch (e.why()) {
                case REASON -> messages.get("wb.report.error.reason", Integer.toString(WorkbenchReports.MAX_REASON));
                case STALE -> messages.get("wb.report.error.stale");
                case CLOSED -> messages.get("wb.report.error.closed");
            };
        }
        if (!"true".equalsIgnoreCase(htmx)) {
            // the page says what happened
            redirect.addFlashAttribute("notice", status);
            return "redirect:/console/workbench/" + listing;
        }
        response.setStatus(code.value());
        response.setHeader(ConsoleWorkbenchController.LISTING_HEADER, listing.toString());
        model.addAttribute("status", status);
        model.addAttribute("controls", controls);
        return REPORTED;
    }
}
