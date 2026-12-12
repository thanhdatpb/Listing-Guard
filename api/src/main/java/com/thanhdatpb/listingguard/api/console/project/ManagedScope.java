package com.thanhdatpb.listingguard.api.console.project;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.Scope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The scope of a page that works on one project at a time and only on the projects the person may manage in some way (ADR-066): the people of a
 * project, its brands. The picker lists those projects; the one chosen (in the address, else the one the person left last time, else the first) is
 * the project of the page. A project that the person may not see at all is a 404 ({@link ProjectAccess#scope}); one they see and may not manage is not offered.
 */
public final class ManagedScope {

    private ManagedScope() {
    }

    /** @return the scope with exactly one project chosen, or empty when the person manages none */
    public static Optional<Scope> of(ProjectAccess rules, Actor actor, String requested, Operation operation) {
        Scope all = rules.scope(actor, requested);
        List<Project> mine = all.projects().stream().filter(project -> rules.can(actor, operation, project.id(), null)).toList();
        if (mine.isEmpty()) {
            return Optional.empty();
        }
        UUID chosen = all.selected() != null && mine.stream().anyMatch(project -> project.id().equals(all.selected())) ? all.selected() : mine.get(0).id();
        return Optional.of(new Scope(mine, chosen, false));
    }
}
