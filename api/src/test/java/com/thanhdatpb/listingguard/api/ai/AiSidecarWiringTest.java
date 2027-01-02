package com.thanhdatpb.listingguard.api.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.policy.EmbeddingConfig;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class AiSidecarWiringTest {

    /** What every part that retrieves policy text does: it asks for "an embedding provider". */
    record PolicyConsumer(EmbeddingProvider provider) {
    }

    @Configuration(proxyBeanMethods = false)
    static class Consumer {
        @Bean
        PolicyConsumer policyConsumer(EmbeddingProvider embeddings) {
            return new PolicyConsumer(embeddings);
        }
    }

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(AiSidecarConfig.class, EmbeddingConfig.class, Consumer.class)
            .withPropertyValues("listing-guard.embedding.provider=hashing", "listing-guard.embedding.ollama.dimensions=768");

    @Test
    void withoutAnAddressThereIsNoClientAndOcrSaysItIsNotEnabled() {
        context.withPropertyValues("listing-guard.ai.sidecar.base-url=").run(running -> {
            assertThat(running).hasNotFailed();
            assertThat(running).doesNotHaveBean(SidecarClient.class);
            assertThat(running.containsBean("sidecarEmbeddingProvider")).isFalse();
            assertThat(running.getBean(OcrReader.class).state()).isEqualTo(SidecarState.NOT_ENABLED);
        });
    }

    @Test
    void withAnAddressNobodyListensToTheApplicationStartsAndThePolicyProviderIsUntouched() {
        context.withPropertyValues("listing-guard.ai.sidecar.base-url=http://127.0.0.1:9", "listing-guard.ai.sidecar.connect-timeout=500ms")
                .run(running -> {
                    assertThat(running).hasNotFailed();
                    assertThat(running.getBean(PolicyConsumer.class).provider().dimensions()).isEqualTo(768);
                    SidecarEmbeddingProvider sidecar = (SidecarEmbeddingProvider) running.getBean("sidecarEmbeddingProvider");
                    assertThat(sidecar.dimensions()).isEqualTo(384);
                    assertThat(sidecar.state()).isEqualTo(SidecarState.NOT_READY);
                    assertThat(running.getBean(OcrReader.class).state()).isEqualTo(SidecarState.NOT_READY);
                });
    }

    @Test
    void theCustomGatewayIsNeverASidecar() {
        context.withPropertyValues("listing-guard.ai.sidecar.base-url=https://codex-api.2007.stream/v1").run(running -> {
            assertThat(running).hasFailed();
            assertThat(running.getStartupFailure()).rootCause().hasMessageContaining("custom gateway");
        });
    }

    @Test
    void anAddressThatIsNotOneStopsTheStartUp() {
        context.withPropertyValues("listing-guard.ai.sidecar.base-url=ai-sidecar:8000")
                .run(running -> assertThat(running).hasFailed());
    }
}
