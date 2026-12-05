package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.capabilities.CapabilitiesService;
import com.thanhdatpb.listingguard.api.console.reaudit.ReauditService;
import com.thanhdatpb.listingguard.api.plan.PlanService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * The console home page (ADR-034): what the tool did this week for the signed-in account's client (listings checked, held back by an
 * ERROR, trademark holds by source, the reported false-positive rate), an eight-week chart, the rules most often marked false
 * positive, shortcuts, and the plan and usage at the foot. With no data yet it shows how to start instead of zeros.
 */
@Controller
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ConsoleDashboardController {

    private final PlanService plans;
    private final ConsoleHomeService home;
    private final ReauditService reaudit;
    private final CapabilitiesService capabilities;
    private final ConsolePilot pilot;
    private final ConsoleAccountRoles roles;
    private final RoleHomeService roleHome;
    /** The card of the background audit (ADR-061); nothing is injected while the audit is off. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.console.workspace.AuditHomeCard> auditCard;

    @org.springframework.beans.factory.annotation.Autowired
    void setAuditCard(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.console.workspace.AuditHomeCard> card) {
        this.auditCard = card;
    }

    /** The work queue (ADR-073): where a person who sells starts in the workspace console; absent while it is off. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.queue.QueueService> queue;
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess> workspaceAccess;
    private ConsoleMode mode;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setQueue(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.queue.QueueService> queue,
                  org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess> workspaceAccess, ConsoleMode mode) {
        this.queue = queue;
        this.workspaceAccess = workspaceAccess;
        this.mode = mode;
    }

    /** What the person is in the projects (ADR-075); absent while the projects are off. */
    private org.springframework.beans.factory.ObjectProvider<ConsoleLandingProfile> landing;
    private boolean boards;

    @org.springframework.beans.factory.annotation.Autowired
    void setLanding(org.springframework.beans.factory.ObjectProvider<ConsoleLandingProfile> landing,
                    @org.springframework.beans.factory.annotation.Value("${listing-guard.workspace.dashboards.enabled:false}") boolean boards) {
        this.landing = landing;
        this.boards = boards;
    }

    /**
     * Where opening the console takes this person (ADR-075, extending ADR-058 and ADR-073 §9): in the workspace console, for a person who did not choose the home
     * page and did not ask for it. A lead starts on the boards, a reviewer on the review queue, a seller on their work. Null: the home page.
     */
    private String startsAt(ConsoleUser user, String view) {
        var service = queue == null ? null : queue.getIfAvailable();
        if (mode == null || !mode.workspace() || view != null) {
            return null;
        }
        var access = workspaceAccess.getIfAvailable();
        var actor = access == null ? null : access.actor(user).orElse(null);
        if (actor == null || actor.role() == ConsoleRole.ADMIN || (service != null && "HOME".equals(service.startPage(actor)))) {
            return null;
        }
        var profiles = landing == null ? null : landing.getIfAvailable();
        if (actor.role() == ConsoleRole.OWNER && profiles != null) {
            return service != null && boards && profiles.leads(actor) ? "/console/workspace/dashboard" : "/console/projects";
        }
        if (profiles != null && service != null) {
            var profile = profiles.of(actor).orElse(null);
            if (profile == RoleNav.Profile.LEAD && boards && profiles.leads(actor)) {
                return "/console/workspace/dashboard";
            }
            if (profile == RoleNav.Profile.REVIEWER && profiles.reviewsSomewhere(actor)) {
                return "/console/workspace/review";
            }
        }
        return service != null && service.opensHere(actor) ? "/console/workspace/queue" : null;
    }

    public ConsoleDashboardController(PlanService plans, ConsoleHomeService home, ReauditService reaudit,
                                      CapabilitiesService capabilities, ConsolePilot pilot, ConsoleAccountRoles roles,
                                      RoleHomeService roleHome) {
        this.roles = roles;
        this.roleHome = roleHome;
        this.plans = plans;
        this.home = home;
        this.reaudit = reaudit;
        this.capabilities = capabilities;
        this.pilot = pilot;
    }

    /** The projects of a person (ADR-066); absent while they are off. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess> projects;

    @org.springframework.beans.factory.annotation.Autowired
    void setProjects(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess> projects) {
        this.projects = projects;
    }

    /** Whether a person who has just signed in is to say first which project they start in (UX-7). */
    private boolean choosesProject(ConsoleUser user) {
        var access = projects == null ? null : projects.getIfAvailable();
        if (access == null || mode == null || !mode.workspace() || workspaceAccess == null) {
            return false;
        }
        var people = workspaceAccess.getIfAvailable();
        return people != null && people.actor(user).map(access::choosesFirst).orElse(false);
    }

    @GetMapping({"/console", "/console/"})
    public String dashboard(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "days", required = false) String days,
                            @RequestParam(name = "view", required = false) String view, Model model, HttpServletRequest request,
                            HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        // asked once, and only on the way in: every later visit finds nothing to take
        if (view == null && SignInSession.takeArrival(request.getSession(false)) && choosesProject(user)) {
            return "redirect:/console/start";
        }
        String start = startsAt(user, view);
        if (start != null) {
            return "redirect:" + start;
        }
        var card = auditCard == null ? null : auditCard.getIfAvailable();
        if (card != null) {
            model.addAttribute("auditHome", card.of(user).orElse(null));
        }
        if (pilot.roleHome()) {
            var account = roles.account(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
            model.addAttribute("pilotCapabilities", capabilities.forConsole(user.clientId()));
            if (account.getRole() == ConsoleRole.ADMIN) {
                int period = switch (days == null ? "30" : days) {
                    case "7" -> 7;
                    case "90" -> 90;
                    default -> 30;
                };
                model.addAttribute("overview", roleHome.overview(user.clientId(), roleHome.period(period)));
                model.addAttribute("periods", java.util.List.of(7, 30, 90));
                return "console/manager-home";
            }
            model.addAttribute("work", roleHome.work(user.clientId(), account.getId()));
            return "console/member-home";
        }
        model.addAttribute("email", user.email());
        model.addAttribute("usage", plans.usage(user.clientId()));
        model.addAttribute("home", home.home(user.clientId()));
        if (pilot.enabled()) {
            model.addAttribute("pilotCapabilities", capabilities.forConsole(user.clientId()));
        }
        // the catalog changed since a scope was last re-audited (ADR-035)
        model.addAttribute("reauditNotice", reaudit.notice(user.clientId()).orElse(null));
        return "console/dashboard";
    }
    @PostMapping("/console/home/hide-guide")
    public String hideGuide(@AuthenticationPrincipal ConsoleUser user,
                            RedirectAttributes redirect) {
        if (!pilot.roleHome()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var account = roles.account(user).filter(row -> row.getRole() == ConsoleRole.MEMBER)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        roleHome.hideGuide(user.clientId(), account.getId());
        redirect.addFlashAttribute("guideSaved", true);
        return "redirect:/console/";
    }
}
