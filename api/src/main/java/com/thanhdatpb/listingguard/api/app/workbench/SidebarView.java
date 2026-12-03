package com.thanhdatpb.listingguard.api.app.workbench;

import com.thanhdatpb.listingguard.api.app.Coded;
import java.util.List;
import java.util.UUID;

/**
 * The left column of the Workbench (ADR-081 §2.2): the listings around the open one, in the order and under the filter of the list the person came from. Plain data;
 * the state of each listing's last audit is a {@link Coded}.
 */
public record SidebarView(List<Row> rows, String query) {

    /** One listing. {@code child} is a variation row (it is shown indented under its parent); {@code state} is null when the listing was never audited. */
    public record Row(UUID id, String sku, String title, boolean child, Coded state, boolean current) {
    }
}
