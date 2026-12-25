package com.thanhdatpb.listingguard.api.workspace.designcheck;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetProperties;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetStore;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditContexts;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires "Kiểm thiết kế" (ADR-111), off by default ({@code listing-guard.workspace.design-check.enabled}). It stands on the pictures of listings (their store,
 * limits and reading job), the projects (the role DESIGNER) and the background audit (its trademark path): with the flag on and one of them off the application
 * does not start, so a half-working screen is never served.
 */
@Configuration(proxyBeanMethods = false)
public class DesignCheckConfig {

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.design-check.enabled")
    DesignChecks designChecks(ObjectProvider<AssetStore> store, ObjectProvider<ListingAssets> assets, ObjectProvider<AssetProperties> properties,
                              ObjectProvider<ProjectAccess> projects, ObjectProvider<WorkspaceAccess> access, ObjectProvider<ListingAuditor> auditor,
                              ObjectProvider<AuditContexts> contexts, TrademarkCheckService trademarks, JdbcTemplate jdbc, TransactionTemplate transactions,
                              ObjectMapper mapper, Clock clock) {
        AssetStore configured = store.getIfAvailable();
        ListingAssets pictures = assets.getIfAvailable();
        ProjectAccess rules = projects.getIfAvailable();
        WorkspaceAccess workspace = access.getIfAvailable();
        ListingAuditor audit = auditor.getIfAvailable();
        AuditContexts context = contexts.getIfAvailable();
        if (configured == null || pictures == null || rules == null || workspace == null || audit == null || context == null) {
            throw new IllegalStateException("listing-guard.workspace.design-check.enabled needs the pictures of listings (listing-guard.workspace.assets.enabled "
                    + "and a folder), the projects (listing-guard.workspace.projects.enabled) and the background audit of the listing workspace.");
        }
        return new DesignChecks(configured, rules, workspace, pictures, audit, context, trademarks, jdbc, transactions, mapper, clock, new DesignSteps(jdbc, clock),
                properties.getObject().concurrentUploads());
    }

    /** Giving a checked design to a seller (ADR-124): part of the design check, with no switch of its own. */
    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.design-check.enabled")
    DesignHandoffs designHandoffs(DesignChecks checks, ProjectAccess projects, ListingEditor listings, JdbcTemplate jdbc, Clock clock) {
        return new DesignHandoffs(checks, new DesignSteps(jdbc, clock), projects, listings, jdbc, clock);
    }
}
