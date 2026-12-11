package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.app.search.ListingSearch;
import com.thanhdatpb.listingguard.api.console.ConsoleMode;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * The listings of the quick search of the workspace console (ADR-075), as a fragment of links. What is found and for whom is {@link ListingSearch}; a project the
 * person may not see is a 404.
 */
@Controller
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class ConsoleSearchController {

    private final WorkspaceAccess access;
    private final ListingSearch search;
    private final ConsoleMode mode;

    public ConsoleSearchController(WorkspaceAccess access, ListingSearch search, ConsoleMode mode) {
        this.access = access;
        this.search = search;
        this.mode = mode;
    }

    @GetMapping("/console/workspace/search")
    public String search(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "q", defaultValue = "") String query,
                         @RequestParam(name = "project", required = false) String project, Model model, HttpServletResponse response) {
        if (!mode.workspace()) {
            throw notFound();
        }
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        WorkspaceAccess.Actor actor = access.actor(user).orElseThrow(ConsoleSearchController::notFound);
        model.addAttribute("hits", search.find(actor, project, query).orElseThrow(ConsoleSearchController::notFound));
        return "console/components/nav :: searchResults";
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
