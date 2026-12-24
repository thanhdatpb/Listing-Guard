package com.thanhdatpb.listingguard.api.app.duplicates;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateProperties;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * The near duplicates of a stored listing for a viewer (ADR-080 §1.1, ADR-082 §3.3). Empty when the search is off or the viewer may not see the listing: both are
 * the same "not found", so a page of another project reads as one that does not exist.
 */
@Service
@AppNavEnabled
public class DuplicatesScreen {

    private final ObjectProvider<DuplicateFinder> finder;
    private final ObjectProvider<DuplicateProperties> properties;

    DuplicatesScreen(ObjectProvider<DuplicateFinder> finder, ObjectProvider<DuplicateProperties> properties) {
        this.finder = finder;
        this.properties = properties;
    }

    /** Whether near duplicates are looked for at all. */
    public boolean available() {
        return finder.getIfAvailable() != null;
    }

    /** Whether they are looked for by content too: that needs the AI sidecar, which this does not ask. */
    public boolean comparesContents() {
        DuplicateFinder found = finder.getIfAvailable();
        return found != null && found.comparesContents();
    }

    public Optional<DuplicatesView> of(Viewer viewer, UUID listingId) {
        DuplicateFinder found = finder.getIfAvailable();
        if (found == null || listingId == null) {
            return Optional.empty();
        }
        double threshold = properties.getObject().threshold();
        return found.find(viewer.actor(), listingId).map(result -> new DuplicatesView(listingId, result.state().name(), result.indexed(), result.total(), threshold,
                result.matches().stream().map(match -> new DuplicatesView.Line(match.listingId(), match.sku(), match.title(), match.accountId(), match.accountName(),
                        match.projectId(), match.basis().name(), match.similarity(), match.titleSimilarity())).toList(), result.similarElsewhere()));
    }
}
