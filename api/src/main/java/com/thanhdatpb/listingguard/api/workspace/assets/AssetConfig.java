package com.thanhdatpb.listingguard.api.workspace.assets;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import java.nio.file.Path;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires the pictures of stored listings (ADR-081 §1.4). The store exists wherever a folder is named, so that the {@code admin} job can purge and export; the
 * service that adds and reads pictures exists only while the assets are on.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AssetProperties.class)
public class AssetConfig {

    static final class FolderNamed implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !context.getEnvironment().getProperty("listing-guard.workspace.assets.directory", "").isBlank();
        }
    }

    @Bean
    @Conditional(FolderNamed.class)
    AssetStore assetStore(AssetProperties properties) {
        return new LocalAssetStore(Path.of(properties.directory()));
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.assets.enabled")
    ListingAssets listingAssets(AssetProperties properties, ObjectProvider<AssetStore> store, ObjectProvider<WorkspaceAccess> access, JdbcTemplate jdbc,
                                TransactionTemplate transactions, Clock clock,
                                com.thanhdatpb.listingguard.api.aidisclosure.AiDisclosure disclosure,
                                org.springframework.context.ApplicationEventPublisher events) {
        AssetStore configured = store.getIfAvailable();
        WorkspaceAccess workspace = access.getIfAvailable();
        if (workspace == null || configured == null) {
            throw new IllegalStateException("listing-guard.workspace.assets.enabled needs the listing workspace and the Console "
                    + "(listing-guard.workspace.enabled) and a folder (listing-guard.workspace.assets.directory).");
        }
        return new ListingAssets(properties, configured, workspace, jdbc, transactions, clock, disclosure, events);
    }
}
