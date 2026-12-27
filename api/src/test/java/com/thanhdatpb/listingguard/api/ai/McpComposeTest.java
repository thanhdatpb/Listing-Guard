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

/** The MCP server of the production Compose file (ADR-145): opt-in, capped, never published on the host, and only with the sign-in. */
class McpComposeTest {

    private final Path root = Files.isDirectory(Path.of("deploy")) ? Path.of(".") : Path.of("..");

    @Test
    @SuppressWarnings("unchecked")
    void theMcpServerIsOptInCappedBehindTheSignInAndOnTheInternalNetworkOnly() throws IOException {
        LoaderOptions options = new LoaderOptions();
        options.setMaxAliasesForCollections(200);
        Map<String, Object> compose = new Yaml(options).load(Files.readString(root.resolve("docker-compose.prod.yml")));
        Map<String, Map<String, Object>> services = (Map<String, Map<String, Object>>) compose.get("services");
        Map<String, Object> mcp = services.get("mcp");

        assertThat(mcp).containsEntry("profiles", List.of("mcp"))
                .containsEntry("mem_limit", "${MCP_MEM_LIMIT:-384m}")
                .containsEntry("expose", List.of("8765"))
                .containsKey("healthcheck")
                .doesNotContainKeys("ports", "network_mode");
        assertThat((Map<String, Object>) mcp.get("environment")).containsEntry("LISTING_GUARD_MCP_AUTH", "cloudflare-access");
        assertThat(String.valueOf(services.get("api").get("depends_on"))).doesNotContain("mcp");
    }
}
