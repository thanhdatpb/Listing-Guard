package com.thanhdatpb.listingguard.api.trademark.tsdr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.ListingGuardApplication;
import com.thanhdatpb.listingguard.api.trademark.tsdr.FakeTsdrServer.Behaviour;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The {@code tsdr-status} profile as an operator runs it (ADR-009, "TSDR status check"): the command line, what it refuses,
 * and that the same application started without the profile has no such job. The calls stay off and no key is set.
 */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class TsdrStatusJobProfileTest {

    private static final String KEY = "tsdr-profile-test-key-0123456789";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    @TempDir
    Path catalogs;

    private ConfigurableApplicationContext start(String profile, String... arguments) {
        List<String> all = new ArrayList<>(List.of(
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--listing-guard.trademark.catalogs-dir=" + catalogs));
        all.addAll(List.of(arguments));
        SpringApplicationBuilder builder = new SpringApplicationBuilder(ListingGuardApplication.class)
                .web(WebApplicationType.NONE);
        if (profile != null) {
            builder.profiles(profile);
        }
        return builder.run(all.toArray(String[]::new));
    }

    private void run(String... arguments) {
        start("tsdr-status", arguments).close();
    }

    @Test
    void theJobRefusesWhatItCannotDoAndSaysWhy() {
        // the calls are off by default: a live run has nothing to ask with (Spring Boot 4 hands the runner's exception through)
        assertThatThrownBy(() -> run()).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("download.enabled");
        assertThatThrownBy(() -> run("--listing-guard.trademark.tsdr.download.enabled=true"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("LISTING_GUARD_TSDR_API_KEY");
        assertThatThrownBy(() -> run("stray-argument")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("options only");
        assertThatThrownBy(() -> run("--max-marks=lots", "--dry-run")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("--max-marks");
    }

    private void check(FakeTsdrServer server) {
        run("--check", "--listing-guard.trademark.tsdr.download.enabled=true", "--listing-guard.trademark.tsdr.download.api-key=" + KEY,
                "--listing-guard.trademark.tsdr.download.base-url=" + server.baseUrl(), "--listing-guard.trademark.tsdr.download.allowed-hosts=127.0.0.1",
                "--listing-guard.trademark.tsdr.download.min-interval=0s");
    }

    private static int stored() throws SQLException {
        try (Connection connection = POSTGRES.createConnection("");
             ResultSet rows = connection.createStatement().executeQuery("SELECT (SELECT count(*) FROM tsdr_status) + (SELECT count(*) FROM tsdr_status_run)")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    @Test
    void theCheckSaysWhetherTheKeyAndTheFieldNamesWorkAndNeverPrintsTheKeyOrTheDocument(CapturedOutput output) throws Exception {
        try (FakeTsdrServer server = new FakeTsdrServer()) {
            // it needs no catalog and it ends well
            server.serve(FakeTsdrServer.PROBE, Behaviour.OK, FakeTsdrServer.xml("700", "WORDS OF THE DOCUMENT", "2020-01-02"));
            check(server);
            assertThat(output.getAll()).contains("tsdr-status check: uspto:78787878: HTTP 200", "tsdr-status check: key accepted: yes", "fields.status-code-names: value under markcurrentstatuscode",
                    "status: code 700, class LIVE");

            server.serve(FakeTsdrServer.PROBE, Behaviour.GARBAGE);
            assertThatThrownBy(() -> check(server)).isInstanceOf(IllegalStateException.class).hasMessageContaining("status: not read");

            server.keyOfAnotherService();
            assertThatThrownBy(() -> check(server)).isInstanceOf(IllegalStateException.class).hasMessageContaining("HTTP 404")
                    .hasMessageContaining("key accepted: not proven").hasMessageContaining("was in the answer");

            server.requireKey("a-different-key-0123456789");
            assertThatThrownBy(() -> check(server)).isInstanceOf(IllegalStateException.class).hasMessageContaining("HTTP 401")
                    .hasMessageContaining("key accepted: no.").hasMessageNotContaining(KEY);

            assertThat(server.calls(FakeTsdrServer.PROBE)).as("one call each time").isEqualTo(4);
        }
        assertThat(output.getAll()).doesNotContain(KEY, "WORDS OF THE DOCUMENT", "no status here");
        assertThat(stored()).isZero();
    }

    @Test
    void theCheckGoesAloneAndNeedsTheCalls() {
        assertThatThrownBy(() -> run("--check")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("LISTING_GUARD_TSDR_API_KEY");
        assertThatThrownBy(() -> run("--check", "--dry-run")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no other option");
        assertThatThrownBy(() -> run("--check=90000001")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("takes no value");
    }

    @Test
    void withoutAServedCatalogEvenADryRunStopsBecauseTheMarksComeFromIt() {
        assertThatThrownBy(() -> run("--dry-run")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("needs a served trademark catalog");
    }

    @Test
    void theJobIsNotPartOfTheApiProcess() {
        try (ConfigurableApplicationContext api = start(null)) {
            assertThat(api.getBeansOfType(TsdrStatusRunner.class)).isEmpty();
            // the overlay is there, and off: the answer of the API is unchanged
            assertThat(api.getBean(TsdrStatusOverlay.class).enabled()).isFalse();
            assertThat(api.getBean(TsdrProperties.class).download().enabled()).isFalse();
        }
    }
}
