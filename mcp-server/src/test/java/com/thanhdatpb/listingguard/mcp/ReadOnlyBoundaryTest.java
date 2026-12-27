package com.thanhdatpb.listingguard.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * What the module can never do (ADR-017, ADR-145), checked on its own sources and POM: it reads and checks, its one write is
 * the report of a false alarm, it reaches only the API paths below with GET and POST, and has no database behind it.
 */
class ReadOnlyBoundaryTest {

    private static final Path MAIN = Path.of("src/main/java");

    private static List<Path> mainSources() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN)) {
            return files.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    @Test
    void theServerCanOnlyIssueGetAndPostToTheseApiPaths() {
        assertThat(Arrays.stream(Endpoint.values()).map(Endpoint::method).collect(Collectors.toSet()))
                .isSubsetOf("GET", "POST");
        assertThat(Arrays.stream(Endpoint.values()).map(Endpoint::path)).containsExactlyInAnyOrder(
                "/api/v1/checks",
                "/api/v1/trademark-checks",
                "/api/v1/phrase-screenings",
                "/api/v1/variation-checks",
                "/api/v1/listing-edits",
                "/api/v1/personalization-screenings",
                "/api/v1/rulesets/{marketplace}/limits",
                "/api/v1/usage",
                "/api/v1/capabilities",
                "/api/v1/trademark-watchlist",
                "/api/v1/marks/lookup",
                "/api/v1/marks/screen",
                "/api/v1/data-versions",
                "/api/v1/listing-reviews",
                "/api/v1/phrase-screenings/short",
                "/api/v1/feedback");
    }

    @Test
    void everyToolMapsToADifferentEndpointOfThatList() {
        ToolCatalog catalog = new ToolCatalog(ToolResults.newMapper());

        assertThat(catalog.tools()).extracting(ToolSpec::endpoint).doesNotHaveDuplicates()
                .containsExactlyInAnyOrder(Endpoint.values());
        for (ToolSpec tool : catalog.tools()) {
            // the one POST that changes nothing: a mark screening stores no phrase and counts no quota by default
            assertThat(tool.readOnly()).as(tool.name()).isEqualTo(tool.endpoint().method().equals("GET") || tool.endpoint() == Endpoint.MARK_SCREEN);
        }
    }

    @Test
    void noSourceUsesAWriteMethodOrBuildsARequestFromAnArbitraryMethod() throws IOException {
        Pattern write = Pattern.compile("\\.(PUT|DELETE|PATCH|HEAD|OPTIONS)\\(|\"(PUT|DELETE|PATCH)\"|\\.method\\([^)]");
        for (Path source : mainSources()) {
            assertThat(write.matcher(Files.readString(source)).find()).as(source.toString()).isFalse();
        }
    }

    @Test
    void noSourceReachesTheDatabaseOrAnotherModuleOfTheRepository() throws IOException {
        Pattern forbidden = Pattern.compile(
                "import (java\\.sql|javax\\.sql|jakarta\\.persistence|org\\.springframework|org\\.postgresql"
                        + "|com\\.thanhdatpb\\.listingguard\\.(?!mcp\\b|client\\b))");
        for (Path source : mainSources()) {
            assertThat(forbidden.matcher(Files.readString(source)).find()).as(source.toString()).isFalse();
        }
    }

    @Test
    void thePomHasNoDatabaseNoSpringAndNoOtherModuleOfTheRepository() throws IOException {
        String pom = Files.readString(Path.of("pom.xml"));

        assertThat(pom).doesNotContain("postgresql").doesNotContain("jdbc").doesNotContain("org.springframework")
                .doesNotContain("spring-boot").doesNotContain("flyway");
        // The references to the repository's own group are the parent and the Java client SDK (ADR-023), nothing else.
        long own = Pattern.compile("<groupId>com\\.thanhdatpb\\.listingguard</groupId>").matcher(pom).results().count();
        assertThat(own).as("the parent and the SDK only").isEqualTo(2);
        assertThat(Pattern.compile("<groupId>com\\.thanhdatpb\\.listingguard</groupId>\\s*<artifactId>([^<]+)</artifactId>")
                .matcher(pom).results().map(m -> m.group(1)).toList())
                .containsExactlyInAnyOrder("listing-guard", "listing-guard-client");
    }

    @Test
    void theOnlyEnvironmentVariablesReadAreTheDocumentedOnes() throws IOException {
        Set<String> documented = Set.of(
                McpServerConfig.API_KEY, McpServerConfig.BASE_URL, McpServerConfig.ALLOW_INSECURE_HTTP,
                McpServerConfig.TIMEOUT_SECONDS, McpServerConfig.TRANSPORT, McpServerConfig.HTTP_HOST,
                McpServerConfig.HTTP_PORT, McpServerConfig.AUTH, McpServerConfig.ACCESS_TEAM_DOMAIN, McpServerConfig.ACCESS_AUD,
                McpServerConfig.ACCESS_CERTS_URL, McpServerConfig.PUBLIC_HOST);
        Pattern name = Pattern.compile("\"(LISTING_GUARD_[A-Z_]+)\"");
        for (Path source : mainSources()) {
            name.matcher(Files.readString(source)).results()
                    .forEach(m -> assertThat(documented).as(source + " " + m.group(1)).contains(m.group(1)));
        }
    }
}
