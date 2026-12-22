package com.thanhdatpb.listingguard.api.app;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Builds the {@link Viewer} of a request, for the pages and for {@code /app-api} alike. The account and the grants are the ones the request reads anyway
 * ({@link WorkspaceAccess}), so it adds no statement to a page; both are read again at the next request.
 */
@Component
@AppNavEnabled
public class ViewerResolver {

    private final WorkspaceAccess access;
    private final ConsoleMessages messages;

    public ViewerResolver(WorkspaceAccess access, ConsoleMessages messages) {
        this.access = access;
        this.messages = messages;
    }

    /** Empty for a session whose account no longer belongs to its client: that person sees nothing. */
    public Optional<Viewer> of(ConsoleUser user, Locale locale) {
        return access.actor(user).map(actor -> {
            var rules = access.projects();
            var projects = rules.visibleProjects(actor).stream()
                    .map(p -> new Viewer.Membership(p.id(), p.name(), p.code(), p.enabled(), rules.roleIn(actor, p.id()).orElse(null)))
                    .toList();
            // ADR-111: the projects of a designer are read with the same grants; they are not projects the person sees
            var designing = rules.designerProjects(actor).stream()
                    .map(p -> new Viewer.Membership(p.id(), p.name(), p.code(), p.enabled(), ProjectRole.DESIGNER)).toList();
            return new Viewer(actor.accountId(), actor.clientId(), actor.email(), actor.role(), projects, locale, messages.zone(), designing);
        });
    }
}
