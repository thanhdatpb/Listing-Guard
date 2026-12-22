package com.thanhdatpb.listingguard.api.app;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Who is looking (ADR-080 §1.1.2): the signed-in account, its client role and its role in each project it sees, with the language and the zone of the page. It is
 * built once at the edge of HTTP ({@link ViewerResolver}) from what the database says now, so a service takes it as a value and never reads the security context.
 */
public record Viewer(UUID accountId, UUID clientId, String email, ConsoleRole clientRole, List<Membership> projects, Locale locale, ZoneId zone,
                     List<Membership> designing) {

    /** A project the viewer sees. {@code role} is null for an ADMIN who is not in it; an OWNER is a LEAD of every project (ADR-066). */
    public record Membership(UUID id, String name, String code, boolean enabled, ProjectRole role) {
    }

    /**
     * @param designing the projects in which the viewer is a DESIGNER (ADR-111). They are not in {@code projects}: a designer does not see the project, only
     *                  their own design checks in it
     */
    public Viewer {
        projects = List.copyOf(projects);
        designing = List.copyOf(designing);
    }

    /** A viewer who is a DESIGNER nowhere. */
    public Viewer(UUID accountId, UUID clientId, String email, ConsoleRole clientRole, List<Membership> projects, Locale locale, ZoneId zone) {
        this(accountId, clientId, email, clientRole, projects, locale, zone, List.of());
    }

    /** Whether the viewer is a DESIGNER in at least one project (ADR-111). */
    public boolean designer() {
        return !designing.isEmpty();
    }

    /** Whether the viewer is a designer and nothing else: a MEMBER who sees no project and checks designs in one (ADR-111). Only the design check is theirs. */
    public boolean designerOnly() {
        return clientRole == ConsoleRole.MEMBER && projects.isEmpty() && designer();
    }

    /** Whether the viewer has this role in at least one project. */
    public boolean has(ProjectRole role) {
        return projects.stream().anyMatch(project -> project.role() == role);
    }

    public boolean trademarkReviewer() {
        return clientRole == ConsoleRole.TRADEMARK_REVIEWER;
    }

    public boolean admin() {
        return clientRole == ConsoleRole.ADMIN;
    }

    public boolean owner() {
        return clientRole == ConsoleRole.OWNER;
    }

    /** The same person as the rules of the workspace know them. */
    public Actor actor() {
        return new Actor(accountId, clientId, email, admin(), clientRole);
    }
}
