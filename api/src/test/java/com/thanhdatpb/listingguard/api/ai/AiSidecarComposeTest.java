package com.thanhdatpb.listingguard.api.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;

/** The sidecar has no authentication (ADR-081): in both Compose files it is opt-in, capped and never published on the host. */
class AiSidecarComposeTest {

    private final Path root = Files.isDirectory(Path.of("deploy")) ? Path.of(".") : Path.of("..");

    @Test
    @SuppressWarnings("unchecked")
    void theSidecarIsOptInCappedAndOnTheInternalNetworkOnly() throws IOException {
        for (String file : List.of("docker-compose.yml", "docker-compose.prod.yml")) {
            LoaderOptions options = new LoaderOptions();
            options.setMaxAliasesForCollections(200);
            Map<String, Object> compose = new Yaml(options).load(Files.readString(root.resolve(file)));
            Map<String, Map<String, Object>> services = (Map<String, Map<String, Object>>) compose.get("services");
            Map<String, Object> sidecar = services.get("ai-sidecar");

            assertThat(sidecar).as(file).containsEntry("profiles", List.of("ai"))
                    .containsEntry("mem_limit", "${AI_SIDECAR_MEM_LIMIT:-3g}")
                    .containsEntry("expose", List.of("8000"))
                    .doesNotContainKeys("ports", "network_mode");
            assertThat((Map<String, Object>) services.get("api").get("environment")).as(file)
                    .containsEntry("LISTING_GUARD_AI_SIDECAR_BASE_URL", "${LISTING_GUARD_AI_SIDECAR_BASE_URL:-}");
            // a plain `up` must not wait for a service that its profile leaves out
            assertThat(String.valueOf(services.get("api").get("depends_on"))).doesNotContain("ai-sidecar");
        }
    }
}
