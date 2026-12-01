package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardsEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Whether the menu shows "Bảng điều hành" (ADR-074): to an OWNER and to a lead of a project. Absent while the dashboards are off, and then the menu is what it was.
 * It asks the grants the request reads anyway, so a page makes no statement more.
 */
@ControllerAdvice(basePackages = "com.thanhdatpb.listingguard.api.console")
@DashboardsEnabled
public class BoardNavAdvice {

    private final WorkspaceAccess access;

    public BoardNavAdvice(WorkspaceAccess access) {
        this.access = access;
    }

    @ModelAttribute("boardNav")
    public Boolean boardNav(@AuthenticationPrincipal ConsoleUser user) {
        if (user == null) {
            return null;
        }
        return access.actor(user).map(actor -> access.projects().visibleProjects(actor).stream()
                .anyMatch(p -> access.projects().roleIn(actor, p.id()).filter(role -> role == ProjectRole.LEAD).isPresent())).orElse(false);
    }
}
