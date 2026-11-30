package com.thanhdatpb.listingguard.api.workspace;

import java.util.List;
import java.util.UUID;

/**
 * What the workspace says happened, for whoever listens (ADR-061). Nothing in the workspace waits for an answer; with the background audit
 * off, nobody listens and the events change nothing. They carry ids, never a listing's text.
 */
public final class WorkspaceEvents {

    private WorkspaceEvents() {
    }

    /** An import wrote these listings (new or changed); it is published inside the import's transaction and heard after it commits. */
    public record ListingsImported(UUID clientId, UUID accountId, List<UUID> listingIds, UUID actorId) {

        public ListingsImported {
            listingIds = List.copyOf(listingIds);
        }
    }

    /** A bulk fix or its undo wrote these listings of one account (ADR-073): they are audited in the queue, after the commit, as one run. */
    public record ListingsChanged(UUID clientId, UUID accountId, List<UUID> listingIds, UUID actorId) {

        public ListingsChanged {
            listingIds = List.copyOf(listingIds);
        }
    }

    /**
     * Something the dashboards count changed (ADR-074): a listing, an audit result, an export or a verdict of an account. Heard after the commit when the
     * dashboards are on; nobody else listens. {@code accountId} is null when only the listing is known.
     */
    public record DataTouched(UUID clientId, UUID accountId, UUID listingId) {
    }

    /** One listing was saved by a person (the editor of a later change). It is audited at once, in the same request. */
    public record ListingSaved(UUID clientId, UUID listingId) {
    }
}
