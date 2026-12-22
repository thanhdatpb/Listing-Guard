package com.thanhdatpb.listingguard.api.workspace.takedown;

import com.thanhdatpb.listingguard.api.workspace.assets.AssetStore;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Wires the designs that were taken down (ADR-119), off by default ({@code listing-guard.workspace.takedowns.enabled}). It needs the pictures of listings. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TakedownProperties.class)
public class TakedownConfig {

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.takedowns.enabled")
    TakenDownDesigns takenDownDesigns(ObjectProvider<AssetStore> store, TakedownProperties properties, JdbcTemplate jdbc, TransactionTemplate transactions,
                                      ApplicationEventPublisher events, Clock clock) {
        AssetStore pictures = store.getIfAvailable();
        if (pictures == null) {
            throw new IllegalStateException("listing-guard.workspace.takedowns.enabled needs the pictures of listings (listing-guard.workspace.assets.enabled "
                    + "and a folder).");
        }
        return new TakenDownDesigns(pictures, properties, jdbc, transactions, events, clock);
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.takedowns.enabled")
    PictureHashWorker pictureHashWorker(TakenDownDesigns designs, TakedownProperties properties) {
        return new PictureHashWorker(designs, properties);
    }
}
