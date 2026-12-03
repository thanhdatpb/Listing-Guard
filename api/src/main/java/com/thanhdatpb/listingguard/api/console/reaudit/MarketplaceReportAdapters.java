package com.thanhdatpb.listingguard.api.console.reaudit;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Per-format adapters plug in as beans. Unknown or ambiguous headers are refused. */
@Component
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class MarketplaceReportAdapters {

    private final List<MarketplaceReportAdapter> adapters;

    public MarketplaceReportAdapters(List<MarketplaceReportAdapter> adapters) {
        this.adapters = List.copyOf(adapters);
    }

    public Optional<MarketplaceReportAdapter> find(Marketplace marketplace, List<String> headers) {
        List<MarketplaceReportAdapter> matches = adapters.stream().filter(adapter -> adapter.supports(marketplace, headers)).toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }
}
