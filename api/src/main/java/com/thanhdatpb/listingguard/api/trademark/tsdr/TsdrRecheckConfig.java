package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.trademark.UsptoConvertProperties;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires the on-demand USPTO check (ADR-113), off by default ({@code listing-guard.trademark.tsdr.recheck.enabled}). The worker runs in the API only, never in a
 * one-shot job, and the application does not start with the check on and no way to ask: people would wait for an answer that never comes.
 */
@Configuration(proxyBeanMethods = false)
@TsdrRecheckEnabled
class TsdrRecheckConfig {

    @Bean
    TsdrRecheckStore tsdrRecheckStore(JdbcTemplate jdbc, TransactionTemplate transactions) {
        return new TsdrRecheckStore(jdbc, transactions);
    }

    @Bean
    TsdrRecheck tsdrRecheck(TsdrProperties properties, TsdrRecheckStore requests, TsdrStatusStore answers, Clock clock) {
        return new TsdrRecheck(properties.recheck(), requests, answers, clock);
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    TsdrRecheckWorker tsdrRecheckWorker(TsdrProperties properties, UsptoConvertProperties convert, ResourceLoader resources, TsdrRecheck recheck,
                                        TsdrRecheckStore requests, TsdrStatusStore store, TsdrStatusLock lock, TransactionTemplate transactions, Clock clock)
            throws IOException {
        if (!properties.download().enabled() || !properties.download().hasKey()) {
            throw new IllegalStateException("listing-guard.trademark.tsdr.recheck.enabled needs listing-guard.trademark.tsdr.download.enabled=true and "
                    + "LISTING_GUARD_TSDR_API_KEY.");
        }
        UsptoStatusMap statusMap = UsptoStatusMap.parse(resources.getResource(convert.statusMap()).getContentAsString(StandardCharsets.UTF_8));
        TsdrClient client = new TsdrClient(properties.download().within(properties.recheck()), clock, duration -> Thread.sleep(duration.toMillis()));
        return new TsdrRecheckWorker(properties.recheck(), recheck, requests, store, lock, client, new TsdrAnswers(properties.fields(), statusMap, clock),
                transactions, clock);
    }
}
