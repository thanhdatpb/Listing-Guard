package com.thanhdatpb.listingguard.api.console.project;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Tells every console page which project entries the reader's menu has (ADR-066): an entry shows when the reader may do what its page does in at
 * least one project, so a seller sees none of them and a lead sees the pages of their own project. It exists only while the projects are on; without
 * it {@code projectNav} is absent and the menu is the one of before. The pages themselves ask {@link com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess}
 * again: the menu is a convenience, never the check.
 */
@ControllerAdvice(basePackages = "com.thanhdatpb.listingguard.api.console")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@ProjectsEnabled
public class ProjectNavAdvice {

    /**
     * @param projects  the page of the projects (an OWNER or an ADMIN)
     * @param members   the page of the people of a project
     * @param brands    the page of the brands of a project
     * @param accounts  the page of the seller accounts and their templates
     * @param watchlist the page of the trademark watchlist (the client's own for an OWNER or an ADMIN, a project's own for its lead)
     * @param ruleProfile the page of the project's rule profile (ADR-067): false while the profiles are off
     */
    public record ProjectNav(boolean projects, boolean members, boolean brands, boolean accounts, boolean watchlist, boolean ruleProfile) {

        public boolean any() {
            return projects || members || brands || accounts || watchlist || ruleProfile;
        }
    }

    private final WorkspaceAccess access;
    private final org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService> profiles;

    public ProjectNavAdvice(WorkspaceAccess access,
                            org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService> profiles) {
        this.access = access;
        this.profiles = profiles;
    }

    @ModelAttribute("projectNav")
    public ProjectNav projectNav() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof ConsoleUser user)) {
            return null;
        }
        return access.actor(user).map(actor -> {
            var rules = access.projects();
            boolean runs = actor.role() == ConsoleRole.OWNER || actor.role() == ConsoleRole.ADMIN;
            return new ProjectNav(runs, rules.canAnywhere(actor, Operation.MANAGE_MEMBERS), rules.canAnywhere(actor, Operation.MANAGE_BRANDS),
                    rules.canAnywhere(actor, Operation.MANAGE_ACCOUNTS), runs || rules.canAnywhere(actor, Operation.MANAGE_WATCHLIST),
                    profiles.getIfAvailable() != null && rules.canAnywhere(actor, Operation.MANAGE_RULE_PROFILE));
        }).orElse(null);
    }
}
