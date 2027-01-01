package com.thanhdatpb.listingguard.api.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.evaluation.listing.BenchmarkCases;
import java.nio.file.Path;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * The live benchmark (docs/llm-live-benchmark.md). It runs only when an approval file is named, so no build reaches a vendor
 * by itself. Providers come from {@code application.yml}, their keys from the environment.
 */
@EnabledIfSystemProperty(named = "ai.benchmark.approval", matches = ".+")
class LiveBenchmarkRunTest {

    @EnableConfigurationProperties(LlmProperties.class)
    static class Configured {
    }

    @Test
    void asksTheApprovedProvidersTheSyntheticCases() {
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Configured.class).run(context -> {
                    var report = LiveBenchmark.run(context.getBean(LlmProperties.class),
                            Path.of(System.getProperty("ai.benchmark.approval")), BenchmarkCases.all(), Clock.systemUTC(),
                            Path.of("target", "ai-benchmark"));
                    assertThat(report.path("status").asText()).as("see api/target/ai-benchmark/report.md")
                            .isNotEqualTo("BLOCKED");
                });
    }
}
