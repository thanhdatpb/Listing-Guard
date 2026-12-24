package com.thanhdatpb.listingguard.api.workspace.look;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.ai.SidecarEngines;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetStore;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.look.PictureThresholds;
import java.nio.file.Path;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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

    /** The operator's thresholds, or the starting ones; a file with a mistake stops the start (ADR-117). */
    @Bean
    PictureThresholds pictureThresholds(@Value("${listing-guard.workspace.picture-thresholds:}") String file) {
        return file.isBlank() ? PictureThresholds.starting() : PictureThresholds.read(Path.of(file.strip()), DesignObjects.load());
    }

    /** The gallery of logos (ADR-118), off by default. Pictures are compared with it only while the search for objects is on, by the same job. */
    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.logo-gallery.enabled")
    LogoGallery logoGallery(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock) {
        return new LogoGallery(jdbc, mapper, clock);
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.design-objects.enabled")
    PictureLooks pictureLooks(PictureThresholds thresholds, ObjectProvider<LogoGallery> gallery, ObjectProvider<AssetStore> store, PictureLooker looker, SidecarEngines engines,
                              Environment environment, JdbcTemplate jdbc, ObjectMapper mapper, Clock clock) {
        AssetStore pictures = store.getIfAvailable();
        if (pictures == null) {
            throw new IllegalStateException("listing-guard.workspace.design-objects.enabled needs the pictures of listings "
                    + "(listing-guard.workspace.assets.enabled and a folder).");
        }
        boolean sidecar = !environment.getProperty("listing-guard.ai.sidecar.base-url", "").isBlank();
        return new PictureLooks(thresholds, gallery.getIfAvailable(), pictures, looker, sidecar, engines::looksOff, jdbc, mapper, clock);
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.design-objects.enabled")
    PictureLookWorker pictureLookWorker(PictureLooks looks, PictureLookProperties properties) {
        return new PictureLookWorker(looks, properties);
    }
}
