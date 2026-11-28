package com.thanhdatpb.listingguard.api.workspace.profile;

import com.thanhdatpb.listingguard.api.workspace.project.ProjectCreated;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Makes a project's profile: version 1 and the default level of every rule of the catalog (ADR-067 §5). It runs when a project is made (inside the
 * transaction that made it), when the application starts for the projects made before the profiles were on, and at the first read of a project that
 * still has none. Idempotent: a project that has a profile is left as it is.
 */
@Component
@RuleProfilesEnabled
public class RuleProfileSeeder {

    private static final Logger log = LoggerFactory.getLogger(RuleProfileSeeder.class);

    private final RuleProfileStore store;
    private final RuleCatalog catalog;
    private final TransactionTemplate transactions;

    public RuleProfileSeeder(RuleProfileStore store, RuleCatalog catalog, TransactionTemplate transactions) {
        this.store = store;
        this.catalog = catalog;
        this.transactions = transactions;
    }

    /** The default level of every rule a project can change. */
    public Map<String, RuleLevel> defaults() {
        Map<String, RuleLevel> defaults = new LinkedHashMap<>();
        catalog.entries().stream().filter(entry -> !entry.locked()).forEach(entry -> defaults.put(entry.key(), entry.defaultLevel()));
        return defaults;
    }

    @EventListener
    void onProjectCreated(ProjectCreated created) {
        ensure(created.clientId(), created.projectId());
    }

    /** Returns whether it made the profile now. */
    public boolean ensure(UUID clientId, UUID projectId) {
        Boolean made = transactions.execute(status -> store.seed(clientId, projectId, defaults(), null));
        if (Boolean.TRUE.equals(made)) {
            log.info("Rule profile of project {} of client {} made", projectId, clientId);
        }
        return Boolean.TRUE.equals(made);
    }

    /** Makes the profile of every project that has none; returns how many. */
    public int ensureAll() {
        int made = 0;
        for (RuleProfileStore.ProjectRef project : store.unseeded()) {
            if (ensure(project.clientId(), project.projectId())) {
                made++;
            }
        }
        return made;
    }
}
