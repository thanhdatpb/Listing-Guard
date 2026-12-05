package com.thanhdatpb.listingguard.api.console;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletResponse;

/**
 * {@code /console/_components}: the style guide of the console (ADR-065), every part of the component library with sample data, in the language of the reader and the colour scheme of their system.
 * Off unless {@code listing-guard.console.style-guide.enabled} is {@code true}, and then for an {@code ADMIN} account only: the operator who sets the flag decides that the page
 * exists, and the console decides who of the signed-in people may open it. With the flag off the path is a 404 for everyone (an ADMIN too), so a deployment that never sets it has
 * no such page. It reads no data of a client and writes nothing: the rows are invented ({@link StyleGuideSamples}).
 */
@Controller
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ConsoleStyleGuideController {

    static final String PATH = "/console/_components";

    private final ConsoleAccountRoles roles;
    private final StyleGuideSamples samples;
    private final boolean enabled;

    public ConsoleStyleGuideController(ConsoleAccountRoles roles, StyleGuideSamples samples,
                                       @Value("${listing-guard.console.style-guide.enabled:false}") boolean enabled) {
        this.roles = roles;
        this.samples = samples;
        this.enabled = enabled;
    }

    @GetMapping(PATH)
    public String page(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "q", required = false) String q, Model model,
                       HttpServletResponse response) {
        allow(user);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        model.addAttribute("q", q == null || q.isBlank() ? null : q.strip());
        model.addAttribute("trail", samples.trail());
        model.addAttribute("tabs", samples.tabs());
        model.addAttribute("steps", samples.steps());
        model.addAttribute("scopeOptions", samples.scopeOptions());
        model.addAttribute("rows", samples.rows());
        model.addAttribute("diff", samples.diff());
        model.addAttribute("comments", samples.comments());
        model.addAttribute("sampleCells", samples.cells());
        model.addAttribute("findings", samples.findings());
        model.addAttribute("impactSample", samples.impact());
        model.addAttribute("evidenceSample", samples.evidence());
        model.addAttribute("line", samples.line());
        model.addAttribute("columns", samples.columns());
        model.addAttribute("boardCard", samples.boardCard());
        model.addAttribute("boardTable", samples.boardTable());
        model.addAttribute("boardEmptyTable", samples.boardEmptyTable());
        model.addAttribute("usage", usage());
        return "console/style-guide";
    }

    /** The sample forms of the page post here and nothing happens: the answer is the page itself. A refusal still applies, so the path never takes a body from anyone else. */
    @PostMapping(PATH)
    public String ignore(@AuthenticationPrincipal ConsoleUser user) {
        allow(user);
        return "redirect:" + PATH;
    }

    private void allow(ConsoleUser user) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (user == null || !roles.isAdmin(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    /** What a page writes to use each part: code, the same in every language, shown under the part. */
    private static Map<String, String> usage() {
        Map<String, String> usage = new LinkedHashMap<>();
        usage.put("findings", "th:replace=\"~{console/components/review :: findingsPanel(${panel}, ${feedbackEnabled == true})}\"   // fieldFindings(id, entries, oob) under an input; page :: stickyAside(id, label, ~{::body})");
        usage.put("header", "th:replace=\"~{console/components/page :: pageHeader(title=#{x.title}, subtitle=#{x.intro}, crumb=null, trail=${trail}, actions=~{::actions})}\"");
        usage.put("chip", "th:replace=\"~{console/components/page :: statusChip('warning', #{x.label})}\"   // neutral, success, warning, error, info");
        usage.put("kpi", "th:replace=\"~{console/components/page :: kpiCard('card-id', #{x.label}, ${value}, null, #{x.note})}\"");
        usage.put("coverage", "th:replace=\"~{console/components/page :: coverageBar('id', #{x.aria}, ${read}, ${total}, #{x.text}, 'partial', #{x.state})}\"   // state: complete, partial or none: a word and a chip, never a colour alone");
        usage.put("tabs", "th:replace=\"~{console/components/page :: tabs('id', #{x.aria}, ${tabs}, ${current})}\"   // stepper(label, steps, current), scopeSwitcher(...)");
        usage.put("empty", "th:replace=\"~{console/components/page :: emptyState('id', null, #{x.title}, #{x.text}, ~{::action})}\"");
        usage.put("list", "filterBar(id, action, '#results', label, ~{::fields}, filtered, resetHref) + table(id, caption, dense, ~{::head}, ~{::rows}) + selectionBar(...) + pager(...)   // console/components/data");
        usage.put("overlay", "dialog(id, title, ~{::body}, ~{::foot}), drawer(...), toastRegion, toast('success', text)   // console/components/overlay; open with data-dialog-open=\"id\"");
        usage.put("review", "diff(id, caption, rows), commentThread(id, title, comments, ~{::form})   // console/components/review");
        usage.put("impact", "impactPreview('id', ${impact}); evidenceDrawer once on a page, opened with data-dialog-open=\"evidence-drawer\" + hx-get; evidencePanel(${evidence}), null when stale   // console/components/impact");
        usage.put("board", "figureList('id', ${figures}); projectCard(${card}) inside <article th:replace>; figureTable(${table})   // console/components/board, records of BoardViews");
        usage.put("chart", "line(chart, id, title), columns(chart, id, title) with ChartModel.line(categories, inputs) / ChartModel.columns(...)   // console/components/chart");
        usage.put("auth", "th:replace=\"~{console/components/auth :: icon('info', 'mail')}\"   // info, warning, neutral; a page on the way in is main.lg-auth with auth :: head, foot and below");
        return usage;
    }

    /** The page in a form the tests can read. */
    static List<String> sections() {
        return List.of("sg-header", "sg-chips", "sg-kpi", "sg-tabs", "sg-empty", "sg-list", "sg-overlay", "sg-review", "sg-charts", "sg-board", "sg-auth");
    }
}
