package com.thanhdatpb.listingguard.api.console.reaudit;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.LiveStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import java.util.List;

/** Read-only port for a marketplace report whose format is known from a real sample (ADR-082 §5.2). */
public interface MarketplaceReportAdapter {

    boolean supports(Marketplace marketplace, List<String> headers);

    /** Reads an already bounded sheet. Account selection, matching, preview and writes belong to the caller. */
    List<Row> read(SheetGrid sheet);

    record Row(int line, String sku, String marketplaceItemId, String storeAccountName, LiveStatus liveStatus) {
    }
}
