package com.thanhdatpb.listingguard.api.workspace.alerts;

import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore.CatalogEntry;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore.RunCatalog;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** {@link MarkChanges} from the stored catalog versions and the runs of each account (until the lots of ADR-079 exist). */
@Component
@ProjectAlertsEnabled
public class CatalogVersionMarkChanges implements MarkChanges {

    static final String REGISTERED = "REGISTERED";
    static final String PENDING = "PENDING";

    private final AlertStore store;

    public CatalogVersionMarkChanges(AlertStore store) {
        this.store = store;
    }

    @Override
    public Lookup load(UUID clientId, Collection<UUID> accountIds, Collection<String> catalogVersions, Collection<String> marks) {
        Map<UUID, List<RunCatalog>> runs = new HashMap<>();
        if (!accountIds.isEmpty()) {
            store.runCatalogs(clientId, accountIds).forEach(run -> runs.computeIfAbsent(run.accountId(), a -> new ArrayList<>()).add(run));
        }
        Set<String> versions = new LinkedHashSet<>(catalogVersions);
        // the version each account was served before each of the ones asked about
        for (List<RunCatalog> history : runs.values()) {
            for (String version : catalogVersions) {
                previous(history, version).ifPresent(run -> versions.add(run.catalogVersion()));
            }
        }
        Map<String, CatalogEntry> entries = new HashMap<>();
        store.catalogEntries(versions, marks).forEach(entry -> entries.put(key(entry.catalogVersion(), entry.markNorm()), entry));
        return new Lookup() {
            @Override
            public Optional<CatalogEntry> entry(String catalogVersion, String markNorm) {
                return Optional.ofNullable(entries.get(key(catalogVersion, markNorm)));
            }

            @Override
            public boolean granted(UUID accountId, String catalogVersion, String markNorm, Instant listingChangedAt) {
                if (!registered(catalogVersion, markNorm)) {
                    return false;
                }
                return previous(runs.getOrDefault(accountId, List.of()), catalogVersion)
                        .filter(run -> !listingChangedAt.isAfter(run.queuedAt()))
                        .flatMap(run -> entry(run.catalogVersion(), markNorm))
                        .filter(entry -> PENDING.equals(entry.status()))
                        .isPresent();
            }

            @Override
            public Optional<String> ended(String catalogVersion, String markNorm) {
                if (catalogVersion == null || registered(catalogVersion, markNorm)) {
                    return Optional.empty();
                }
                String note = "mark_ended:catalog=" + catalogVersion;
                return Optional.of(note.length() > 255 ? note.substring(0, 255) : note);
            }

            private boolean registered(String catalogVersion, String markNorm) {
                return entry(catalogVersion, markNorm).filter(e -> REGISTERED.equals(e.status())).isPresent();
            }
        };
    }

    /** The newest run, in a history that is newest first, of the version served before {@code version}. */
    private static Optional<RunCatalog> previous(List<RunCatalog> history, String version) {
        boolean seen = false;
        for (RunCatalog run : history) {
            if (run.catalogVersion().equals(version)) {
                seen = true;
            } else if (seen) {
                return Optional.of(run);
            }
        }
        return Optional.empty();
    }

    private static String key(String version, String mark) {
        return version + "\n" + mark;
    }
}
