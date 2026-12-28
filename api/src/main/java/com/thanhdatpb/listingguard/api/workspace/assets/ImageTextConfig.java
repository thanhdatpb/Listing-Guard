package com.thanhdatpb.listingguard.api.workspace.assets;

import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Wires the reading of the text on pictures (ADR-104): only with the pictures on and an AI sidecar configured. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ImageTextProperties.class)
public class ImageTextConfig {

    static final class SidecarConfigured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !context.getEnvironment().getProperty("listing-guard.ai.sidecar.base-url", "").isBlank();
        }
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.assets.enabled")
    @Conditional(SidecarConfigured.class)
    ImageTextReader imageTextReader(ListingAssets assets, OcrReader ocr, ImageTextProperties properties, Clock clock,
                                    org.springframework.beans.factory.ObjectProvider<ReadingQueue> queues) {
        return new ImageTextReader(assets, ocr, properties, clock, queues);
    }

    @Bean
    @ConditionalOnBooleanProperty("listing-guard.workspace.assets.enabled")
    @Conditional(SidecarConfigured.class)
    ImageTextWorker imageTextWorker(ImageTextReader reader, ImageTextProperties properties, TrademarkCatalogLock catalogLock) {
        return new ImageTextWorker(reader, properties, catalogLock);
    }
}
