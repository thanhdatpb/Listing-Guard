package com.thanhdatpb.listingguard.api.workspace.alerts;

import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore.CatalogEntry;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/**
 * What the alerts ask about a catalog mark beyond the findings of an audit: what the catalog holds of it, whether it was just granted and whether it
 * ended. {@link CatalogVersionMarkChanges} answers from the catalog versions, which is all there is today. This is the place where the lots of ADR-079
 * (GRANTED and ENDED) plug in: another implementation answers from the lots and writes {@code mark_ended:lot=N}.
 */
public interface MarkChanges {

    /** Reads once what the questions below need for these seller accounts, catalog versions and marks in match form. */
    Lookup load(UUID clientId, Collection<UUID> accountIds, Collection<String> catalogVersions, Collection<String> marks);

    interface Lookup {

        /** The entry of the mark in that catalog version; empty when the version does not hold it. */
        Optional<CatalogEntry> entry(String catalogVersion, String markNorm);

        /**
         * Registered in {@code catalogVersion} and only applied for in the version the account was audited with before, for a listing that was already
         * there then. The rule of "new risk" (ADR-035) calls such a mark known; for an alert it is a mark that was just granted.
         */
        boolean granted(UUID accountId, String catalogVersion, String markNorm, Instant listingChangedAt);

        /** The note of an alert whose mark is no longer registered in that version; empty while it still is. */
        Optional<String> ended(String catalogVersion, String markNorm);
    }
}
