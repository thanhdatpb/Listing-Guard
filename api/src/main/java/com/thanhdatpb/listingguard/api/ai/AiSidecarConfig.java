package com.thanhdatpb.listingguard.api.ai;

import com.thanhdatpb.listingguard.api.llm.LlmRoutePolicy;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.look.SidecarPictureLooker;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.ocr.SidecarOcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Wires the AI sidecar (ADR-081). Without an address no client and no embedding provider exists, and the only beans are an
 * {@link OcrReader} and a {@link PictureLooker} (ADR-112) that say they are not enabled. Building the beans contacts nothing.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AiSidecarProperties.class)
public class AiSidecarConfig {

    private static final Logger log = LoggerFactory.getLogger(AiSidecarConfig.class);

    static final class Configured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !context.getEnvironment().getProperty("listing-guard.ai.sidecar.base-url", "").isBlank();
        }
    }

    @Bean
    @Conditional(Configured.class)
    SidecarClient aiSidecarClient(AiSidecarProperties properties) {
        if (LlmRoutePolicy.stagingOnly(properties.baseUrl())) {
            // pictures and listing text go to the sidecar
            throw new IllegalStateException("listing-guard.ai.sidecar.base-url is the custom gateway, which is for synthetic staging only");
        }
        SidecarClient client = new SidecarClient(properties.baseUrl(), properties.connectTimeout());
        log.info("AI sidecar configured");
        return client;
    }

    @Bean
    OcrReader ocrReader(ObjectProvider<SidecarClient> client, AiSidecarProperties properties) {
        SidecarClient configured = client.getIfAvailable();
        return configured == null ? OcrReader.disabled() : new SidecarOcrReader(configured, properties.ocrTimeout());
    }

    @Bean
    PictureLooker pictureLooker(ObjectProvider<SidecarClient> client, AiSidecarProperties properties) {
        SidecarClient configured = client.getIfAvailable();
        return configured == null ? PictureLooker.disabled() : new SidecarPictureLooker(configured, properties.lookTimeout());
    }

    /**
     * Not a default candidate: whoever asks for "an {@code EmbeddingProvider}" keeps getting the one of the policy corpus
     * (768 dimensions, ADR-012). This one is asked for by name, with {@code @Qualifier("sidecarEmbeddingProvider")}.
     */
    @Bean(defaultCandidate = false)
    @Conditional(Configured.class)
    SidecarEmbeddingProvider sidecarEmbeddingProvider(SidecarClient client, AiSidecarProperties properties) {
        return new SidecarEmbeddingProvider(client, properties.embedTimeout());
    }
}
