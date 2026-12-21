package com.thanhdatpb.listingguard.api.app.search;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.ListingLinks;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingSummary;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * The listings of the quick search (ADR-075): at most {@value #LIMIT} of the projects the person may see, or of the one that was named. The words searched
 * are not logged. The pages of the console and {@code /app-api} both ask here, so they cannot disagree.
 */
@Component
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class ListingSearch {

    static final int LIMIT = 8;
    /** One letter would match nearly every row. */
    private static final int SHORTEST = 2;
    private static final int LONGEST = 100;

    /**
     * One result.
     *
     * @param note the title, and for a row of a family which family it is
     */
    @Schema(name = "SearchHit")
    public record Hit(String href, String sku, String title, String note) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final ConsoleMessages messages;
    private final ListingLinks links;

    ListingSearch(WorkspaceAccess access, WorkspaceListings listings, ConsoleMessages messages, ListingLinks links) {
        this.access = access;
        this.listings = listings;
        this.messages = messages;
        this.links = links;
    }

    /** The results, or empty when {@code project} is not one the person sees. */
    public Optional<List<Hit>> find(WorkspaceAccess.Actor actor, String project, String query) {
        // null while the projects are off: every listing of the client, as the list shows
        Set<UUID> within = null;
        if (access.projects() == null && actor.role() == com.thanhdatpb.listingguard.api.console.ConsoleRole.TRADEMARK_REVIEWER) {
            return Optional.empty();
        }
        if (access.projects() != null) {
            var scope = access.scope(actor, project);
            if (scope.isEmpty()) {
                return Optional.empty();
            }
            within = scope.get().effective();
        }
        String text = query.strip();
        if (text.length() < SHORTEST || text.length() > LONGEST) {
            return Optional.of(List.of());
        }
        return Optional.of(listings.quickFind(actor.clientId(), within, text, LIMIT).stream().map(this::hit).toList());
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
}
