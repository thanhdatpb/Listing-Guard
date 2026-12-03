package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleMode;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingSummary;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
 * The listings of the quick search of the workspace console (ADR-075): a fragment of at most {@value #LIMIT} links. It reads through the filter of the list, in the
 * projects the person may see (or the one of the address); a project they may not see is a 404. The words searched are not logged.
 */
@Controller
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class ConsoleSearchController {

    static final int LIMIT = 8;
    /** One letter would match nearly every row. */
    private static final int SHORTEST = 2;
    private static final int LONGEST = 100;

    /**
     * One result.
     *
     * @param note the title, and for a row of a family which family it is
     */
    public record Hit(String href, String sku, String title, String note) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final ConsoleMessages messages;
    private final ConsoleMode mode;

    private final ListingLinks links;

    public ConsoleSearchController(WorkspaceAccess access, WorkspaceListings listings, ConsoleMessages messages, ConsoleMode mode, ListingLinks links) {
        this.links = links;
        this.access = access;
        this.listings = listings;
        this.messages = messages;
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
        // null while the projects are off: every listing of the client, as the list shows
        Set<UUID> within = null;
        if (access.projects() != null) {
            within = access.scope(actor, project).orElseThrow(ConsoleSearchController::notFound).effective();
        }
        String text = query.strip();
        List<Hit> hits = text.length() < SHORTEST || text.length() > LONGEST ? List.of()
                : listings.quickFind(actor.clientId(), within, text, LIMIT).stream().map(this::hit).toList();
        model.addAttribute("hits", hits);
        return "console/components/nav :: searchResults";
    }

    private Hit hit(ListingSummary row) {
        String note = row.title() == null ? "" : row.title();
        if (row.role() == ListingRole.PARENT) {
            note = messages.get("palette.hit.parent", note);
        } else if (row.role() == ListingRole.CHILD && row.parentSku() != null) {
            note = messages.get("palette.hit.child", note, row.parentSku());
        }
        return new Hit(links.open(row.id()), row.sku(), row.title(), note);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
