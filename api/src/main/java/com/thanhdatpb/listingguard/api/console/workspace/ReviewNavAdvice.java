package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewEnabled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Tells every console page what of the review the reader's menu has (ADR-072): the queue for who reviews somewhere, and what they were told with how much of it is
 * unread. Both come from the grants of the request, so the menu costs no statement. Absent while the review is off, or while no project the reader sees asks for
 * one; the pages ask again.
 */
@ControllerAdvice(basePackages = "com.thanhdatpb.listingguard.api.console")
@ReviewEnabled
public class ReviewNavAdvice {

    public record ReviewNav(boolean queue, int unread) {
    }

    private final WorkspaceAccess access;
    private final ReviewConsole console;

    ReviewNavAdvice(WorkspaceAccess access, ReviewConsole console) {
        this.access = access;
        this.console = console;
    }

    @ModelAttribute("reviewNav")
    public ReviewNav reviewNav() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof ConsoleUser user)) {
            return null;
        }
        return access.actor(user).filter(console::anyRequired)
                .map(actor -> new ReviewNav(!console.reviewable(actor, null).isEmpty(), access.projects().unreadNotices(actor))).orElse(null);
    }
}
