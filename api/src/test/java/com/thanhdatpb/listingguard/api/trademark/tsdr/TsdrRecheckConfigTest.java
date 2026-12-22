package com.thanhdatpb.listingguard.api.trademark.tsdr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.thanhdatpb.listingguard.api.trademark.UsptoConvertProperties;
import java.time.Clock;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * When the on-demand USPTO check exists (ADR-113): only with its own switch, the workspace and the Console on; with a worker only in the API; and never without a
 * way to ask, because people would wait for an answer that does not come.
 */
class TsdrRecheckConfigTest {

    private static final String KEY = "tsdr-config-test-key-0123456789";
    private static final String[] ON = {"listing-guard.workspace.enabled=true", "listing-guard.console.enabled=true",
            "listing-guard.trademark.tsdr.recheck.enabled=true", "listing-guard.trademark.tsdr.recheck.auto-start=false"};
    private static final String[] CALLS = {"listing-guard.trademark.tsdr.download.enabled=true", "listing-guard.trademark.tsdr.download.api-key=" + KEY};

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({TsdrProperties.class, UsptoConvertProperties.class})
    static class Surroundings {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        JdbcTemplate jdbcTemplate() {
            return mock(JdbcTemplate.class);
        }

        @Bean
        TransactionTemplate transactionTemplate() {
            return mock(TransactionTemplate.class);
        }

        @Bean
        TsdrStatusStore tsdrStatusStore(JdbcTemplate jdbc) {
            return new TsdrStatusStore(jdbc);
        }

        @Bean
        TsdrStatusLock tsdrStatusLock() {
            return new TsdrStatusLock(mock(DataSource.class));
        }
    }

    private final WebApplicationContextRunner api = new WebApplicationContextRunner().withUserConfiguration(Surroundings.class, TsdrRecheckConfig.class);
    private final ApplicationContextRunner job = new ApplicationContextRunner().withUserConfiguration(Surroundings.class, TsdrRecheckConfig.class);

    @Test
    void offByDefaultAndWithoutTheWorkspaceOrTheConsoleThereIsNothing() {
        api.withPropertyValues(CALLS).run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(TsdrRecheck.class)
                .doesNotHaveBean(TsdrRecheckWorker.class));
        api.withPropertyValues(CALLS).withPropertyValues(ON).withPropertyValues("listing-guard.workspace.enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(TsdrRecheck.class));
        api.withPropertyValues(CALLS).withPropertyValues(ON).withPropertyValues("listing-guard.console.enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(TsdrRecheck.class));
    }

    @Test
    void onItNeedsTheCallsAndTheKeyOrTheApiDoesNotStart() {
        api.withPropertyValues(ON).run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("download.enabled=true")
                .hasMessageContaining("LISTING_GUARD_TSDR_API_KEY"));
        api.withPropertyValues(ON).withPropertyValues("listing-guard.trademark.tsdr.download.enabled=true")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("LISTING_GUARD_TSDR_API_KEY"));
        api.withPropertyValues(ON).withPropertyValues("listing-guard.trademark.tsdr.download.api-key=" + KEY)
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("download.enabled=true").hasMessageNotContaining(KEY));
        api.withPropertyValues(ON).withPropertyValues(CALLS).run(context -> assertThat(context).hasSingleBean(TsdrRecheck.class)
                .hasSingleBean(TsdrRecheckWorker.class));
    }

    @Test
    void aOneShotJobHasNoWorkerWhateverTheSwitchSays() {
        job.withPropertyValues(ON).run(context -> assertThat(context).hasNotFailed().hasSingleBean(TsdrRecheck.class).doesNotHaveBean(TsdrRecheckWorker.class));
    }
}
