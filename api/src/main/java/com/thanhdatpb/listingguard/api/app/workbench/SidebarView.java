package com.thanhdatpb.listingguard.api.app.workbench;

import com.thanhdatpb.listingguard.api.app.Coded;
import java.util.List;
import java.util.UUID;

/**
 * The left column of the workbench (ADR-081 §2.2): the listings around the open one, in the order of the list. {@code scope} is {@code family} when they
 * are the rows of the open listing's set, {@code list} when they are the account's listings under the filter of the list the person came from.
 * {@code query} is the query of that list, kept on every link.
 */
public record SidebarView(Coded scope, List<Row> rows, boolean moreBefore, boolean moreAfter, String query) {

    /**
     * One listing. {@code child} is a variation row (shown indented under its parent); {@code risk} is the state of the last audit, {@code none} for a listing
     * never audited; a frontend shows it with a shape and words, not colour alone.
     */
    public record Row(UUID id, String sku, String title, boolean child, Coded risk, boolean current) {
    }
}
