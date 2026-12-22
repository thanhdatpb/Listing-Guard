package com.thanhdatpb.listingguard.api.workspace.look;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetStore;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Wires the search for listed objects in pictures (ADR-112), off by default ({@code listing-guard.workspace.design-objects.enabled}). It needs the pictures of
 * listings; without the AI sidecar every picture says it was not looked at.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PictureLookProperties.class)
public class PictureLookConfig {

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.design-objects.enabled")
    PictureLooks pictureLooks(ObjectProvider<AssetStore> store, PictureLooker looker, Environment environment, JdbcTemplate jdbc, ObjectMapper mapper,
                              Clock clock) {
        AssetStore pictures = store.getIfAvailable();
        if (pictures == null) {
            throw new IllegalStateException("listing-guard.workspace.design-objects.enabled needs the pictures of listings "
                    + "(listing-guard.workspace.assets.enabled and a folder).");
        }
        boolean sidecar = !environment.getProperty("listing-guard.ai.sidecar.base-url", "").isBlank();
        return new PictureLooks(pictures, looker, sidecar, jdbc, mapper, clock);
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.design-objects.enabled")
    PictureLookWorker pictureLookWorker(PictureLooks looks, PictureLookProperties properties) {
        return new PictureLookWorker(looks, properties);
    }
}
