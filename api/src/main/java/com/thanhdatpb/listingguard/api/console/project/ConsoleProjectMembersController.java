package com.thanhdatpb.listingguard.api.console.project;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.Scope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Member;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The people of a project (ADR-066): add a person with a role, change the role, remove, and move every listing one person is responsible for to
 * another (a preview first, then the move; each move is kept in the history). A lead runs the page for their own project; an OWNER or an ADMIN for
 * every project. A new person is not made here: console accounts come from {@code account import} (ADR-053) and the sign-in list of Cloudflare Access
 * ({@code docs/pilot-setup-checklist.md}); this page only gives an existing account of the client a role in the project.
 */
@Controller
@RequestMapping("/console/project-members")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@ProjectsEnabled
public class ConsoleProjectMembersController {

    public record MemberRow(UUID accountId, String email, String role, String roleLabel, String since, boolean self) {
    }

    public record TransferRow(String when, String from, String to, String by, int listings) {
    }

    private final WorkspaceAccess access;
    private final ProjectAccess rules;
    private final ProjectService projects;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;

    public ConsoleProjectMembersController(WorkspaceAccess access, ProjectAccess rules, ProjectService projects, ConsoleAccountRoles roles,
                                           ConsoleMessages messages) {
        this.access = access;
        this.rules = rules;
        this.projects = projects;
        this.roles = roles;
        this.messages = messages;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private Scope scope(Actor actor, String project) {
        try {
            return ManagedScope.of(rules, actor, project, Operation.MANAGE_MEMBERS).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        } catch (ProjectException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String roleLabel(ProjectRole role) {
        return messages.get("project.role." + role.name().toLowerCase(java.util.Locale.ROOT));
    }

    @GetMapping
    public String page(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "project", required = false) String project,
                       @RequestParam(name = "from", required = false) String from, @RequestParam(name = "to", required = false) String to,
                       Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        fill(model, actor, scope(actor, project), uuid(from), uuid(to));
        return "console/project-members";
    }

    private void fill(Model model, Actor actor, Scope scope, UUID from, UUID to) {
        ProjectViews.fill(model, scope, "/console/project-members", messages, false);
        UUID projectId = scope.selected();
        List<Member> members = projects.members(actor, projectId);
        List<MemberRow> rows = new ArrayList<>();
        for (Member member : members) {
            rows.add(new MemberRow(member.accountId(), member.email(), member.role().name(), roleLabel(member.role()),
                    ConsoleDates.dateTime(messages, member.since()), member.accountId().equals(actor.accountId())));
        }
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<TransferRow> history = new ArrayList<>();
        projects.transfers(actor, projectId).forEach(t -> history.add(new TransferRow(ConsoleDates.dateTime(messages, t.at()),
                t.from() == null ? "" : emails.getOrDefault(t.from(), ""), t.to() == null ? "" : emails.getOrDefault(t.to(), ""),
                t.movedBy() == null ? "" : emails.getOrDefault(t.movedBy(), ""), t.listings())));
        model.addAttribute("projectId", projectId);
        model.addAttribute("projectName", scope.selectedProject().map(p -> p.name()).orElse(""));
        model.addAttribute("members", rows);
        model.addAttribute("roleChoices", List.of(ProjectRole.values()).stream().map(r -> new String[] {r.name(), roleLabel(r)}).toList());
        model.addAttribute("receivers", members.stream().filter(m -> m.role() != ProjectRole.REVIEWER)
                .map(m -> new String[] {m.accountId().toString(), m.email()}).toList());
        model.addAttribute("history", history);
        model.addAttribute("scopeKeep", Map.of());
        if (from != null && to != null) {
            try {
                ProjectService.TransferPreview preview = projects.previewTransfer(actor, projectId, from, to);
                model.addAttribute("preview", preview);
                model.addAttribute("previewFrom", emails.getOrDefault(from, ""));
                model.addAttribute("previewTo", emails.getOrDefault(to, ""));
            } catch (ProjectException e) {
                model.addAttribute("error", messages.get("project.error." + e.code()));
            }
        }
    }

    private String back(UUID project) {
        return "redirect:/console/project-members?project=" + project;
    }

    private String done(RedirectAttributes redirect, UUID project, Runnable action, String notice) {
        try {
            action.run();
            redirect.addFlashAttribute("notice", messages.get(notice));
        } catch (ProjectException e) {
            if ("not-found".equals(e.code()) || "forbidden".equals(e.code())) {
                throw new ResponseStatusException("forbidden".equals(e.code()) ? HttpStatus.FORBIDDEN : HttpStatus.NOT_FOUND);
            }
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
        }
        return back(project);
    }

    @PostMapping("/add")
    public String add(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam String email, @RequestParam String role,
                      RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = scope(actor, project).selected();
        ProjectRole parsed = ProjectRole.parse(role).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
        return done(redirect, id, () -> projects.putMember(actor, id, email, parsed), "project.members.added");
    }

    @PostMapping("/role")
    public String role(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam UUID account, @RequestParam String role,
                       RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = scope(actor, project).selected();
        ProjectRole parsed = ProjectRole.parse(role).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
        String email = roles.emails(actor.clientId()).get(account);
        if (email == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return done(redirect, id, () -> projects.putMember(actor, id, email, parsed), "project.members.changed");
    }

    @PostMapping("/remove")
    public String remove(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam UUID account, RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = scope(actor, project).selected();
        return done(redirect, id, () -> projects.removeMember(actor, id, account), "project.members.removed");
    }

    /** Step one shows how many listings would move (the GET with {@code from} and {@code to}); this is the move itself. */
    @PostMapping("/transfer")
    public String transfer(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam UUID from, @RequestParam UUID to,
                           RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = scope(actor, project).selected();
        try {
            int moved = projects.transfer(actor, id, from, to);
            redirect.addFlashAttribute("notice", messages.get("project.transfer.done", moved));
        } catch (ProjectException e) {
            if ("not-found".equals(e.code()) || "forbidden".equals(e.code())) {
                throw new ResponseStatusException("forbidden".equals(e.code()) ? HttpStatus.FORBIDDEN : HttpStatus.NOT_FOUND);
            }
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
        }
        return back(id);
    }
}
