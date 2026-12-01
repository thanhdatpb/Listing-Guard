package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.console.RoleNav.Profile;
import com.thanhdatpb.listingguard.api.console.workspace.ReviewConsole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * What a person is in the workspace, for the menu and for the page the console opens on (ADR-075). Everything comes from the grants of the request.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@ProjectsEnabled
public class ConsoleLandingProfile {

    private final WorkspaceAccess access;
    private final ObjectProvider<ReviewConsole> review;

    public ConsoleLandingProfile(WorkspaceAccess access, ObjectProvider<ReviewConsole> review) {
        this.access = access;
        this.review = review;
    }

    /** Empty for a person in no project: their menu stays the full one. */
    public Optional<Profile> of(WorkspaceAccess.Actor actor) {
        if (actor.role() == ConsoleRole.OWNER || actor.role() == ConsoleRole.ADMIN || leads(actor)) {
            return Optional.of(Profile.LEAD);
        }
        if (has(actor, ProjectRole.SELLER)) {
            return Optional.of(Profile.SELLER);
        }
        return has(actor, ProjectRole.REVIEWER) ? Optional.of(Profile.REVIEWER) : Optional.empty();
    }

    /** An OWNER, or the lead of at least one project: the people the dashboards are for (ADR-074). */
    public boolean leads(WorkspaceAccess.Actor actor) {
        return has(actor, ProjectRole.LEAD);
    }

    private boolean has(WorkspaceAccess.Actor actor, ProjectRole role) {
        var rules = access.projects();
        return rules.visibleProjects(actor).stream().anyMatch(p -> rules.roleIn(actor, p.id()).filter(role::equals).isPresent());
    }

    /** Whether any project the person sees asks for a review. */
    public boolean reviewOn(WorkspaceAccess.Actor actor) {
        ReviewConsole console = review.getIfAvailable();
        return console != null && console.anyRequired(actor);
    }

    /** Whether the review queue has something to offer this person: they may review in a project that asks for it. */
    public boolean reviewsSomewhere(WorkspaceAccess.Actor actor) {
        return reviewOn(actor) && !review.getObject().reviewable(actor, null).isEmpty();
    }
}
