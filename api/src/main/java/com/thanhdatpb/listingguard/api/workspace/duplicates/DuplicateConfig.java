package com.thanhdatpb.listingguard.api.workspace.duplicates;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.ai.SidecarEmbeddingProvider;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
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
 * Wires the near-duplicate search (ADR-082 §3). With the switch off nothing exists. With it on and no AI sidecar there is only the finder, which looks for near
 * copies of titles and says the rest is not on; the job that makes the vectors exists only where the sidecar is configured.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DuplicateProperties.class)
public class DuplicateConfig {

    static final class SidecarConfigured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !context.getEnvironment().getProperty("listing-guard.ai.sidecar.base-url", "").isBlank();
        }
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.duplicates.enabled")
    @Conditional(SidecarConfigured.class)
    DuplicateIndex duplicateIndex(JdbcTemplate jdbc, ObjectMapper json, @Qualifier("sidecarEmbeddingProvider") SidecarEmbeddingProvider provider,
                                  DuplicateProperties properties, Clock clock) {
        return new DuplicateIndex(jdbc, json, provider, properties, clock);
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.duplicates.enabled")
    @Conditional(SidecarConfigured.class)
    DuplicateWorker duplicateWorker(DuplicateIndex index, DuplicateProperties properties) {
        return new DuplicateWorker(index, properties);
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.duplicates.enabled")
    DuplicateFinder duplicateFinder(JdbcTemplate jdbc, TransactionTemplate transaction, ObjectProvider<WorkspaceAccess> access,
                                    ObjectProvider<DuplicateIndex> index, DuplicateProperties properties) {
        WorkspaceAccess workspace = access.getIfAvailable();
        if (workspace == null) {
            throw new IllegalStateException("listing-guard.workspace.duplicates.enabled needs the listing workspace (listing-guard.workspace.enabled).");
        }
        return new DuplicateFinder(jdbc, transaction, workspace, properties, index.getIfAvailable());
    }
}
