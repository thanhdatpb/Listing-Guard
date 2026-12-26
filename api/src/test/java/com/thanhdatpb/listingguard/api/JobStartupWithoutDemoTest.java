package com.thanhdatpb.listingguard.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.ApplicationListener;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The one-shot jobs of docker-compose.prod.yml on a server that has the console, the workspace and the projects on and the demo off. A job has no
 * web server, so it may not need anything that only the web application sets up.
 */
@Testcontainers
class JobStartupWithoutDemoTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    /** Thrown once the application has started, so that the job does none of its own work. */
    private static final class Started extends RuntimeException {
    }

    private static SpringApplicationBuilder job(String profile) {
        return new SpringApplicationBuilder(ListingGuardApplication.class).web(WebApplicationType.NONE).profiles(profile);
    }

    /** What compose gives the `admin` job of such a server: no address of the console and no mail server, which only the api is told. */
    private static String[] server(String... command) {
        return Stream.concat(Stream.of(
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                // the workspace asks for upload limits above its import limit (deploy/env.prod.example)
                "--spring.servlet.multipart.max-file-size=25MB",
                "--spring.servlet.multipart.max-request-size=60MB",
                "--listing-guard.console.enabled=true",
                "--listing-guard.workspace.enabled=true",
                "--listing-guard.workspace.projects.enabled=true",
                "--listing-guard.demo.enabled=false"), Stream.of(command)).toArray(String[]::new);
    }

    @Test
    void theAdminJobRunsACommand() {
        PrintStream before = System.out;
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(said, true, StandardCharsets.UTF_8));
            job("admin").run(server("catalog", "word-counts")).close();
        } finally {
            System.setOut(before);
        }
        assertThat(said.toString(StandardCharsets.UTF_8)).contains("No catalog version is stored.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"trademark-import", "design-measure", "logo-gallery", "uspto-convert", "uspto-sync", "uspto-odp-check", "tsdr-status",
            "batch-check", "health-report", "backtest", "policy-diff"})
    void everyOtherJobStarts(String profile) {
        ApplicationListener<ApplicationStartedEvent> stop = event -> {
            throw new Started();
        };
        assertThatThrownBy(() -> job(profile).listeners(stop).run(server())).isInstanceOf(Started.class);
    }
}
