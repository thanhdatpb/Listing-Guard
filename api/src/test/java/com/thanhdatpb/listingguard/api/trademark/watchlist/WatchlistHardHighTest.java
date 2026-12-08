package com.thanhdatpb.listingguard.api.trademark.watchlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.trademark.TrademarkNoiseProperties;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;

/** ADR-082 §1.2: with noise reduction on, watchlist settings below HIGH stop the start-up. */
class WatchlistHardHighTest {

    private static final String SHIPPED = "watchlist/trademark-watchlist-2026-11.yaml";
    private static final TrademarkNoiseProperties ON = new TrademarkNoiseProperties(true, TrademarkNoiseProperties.RULESET);

    private static WatchlistSettings load(String location, TrademarkNoiseProperties noise) {
        return new WatchlistConfig().watchlistSettings(new WatchlistProperties(location, 500, 20, 100, 500, 12, 20), new DefaultResourceLoader(), noise);
    }

    @Test
    void theShippedSettingsAreHighAndStartWithNoiseReduction() {
        assertThat(load("classpath:" + SHIPPED, ON).minimumRisk()).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    void aLowerMinimumStartsOnlyWithoutNoiseReduction(@TempDir Path folder) throws IOException {
        String shipped = new ClassPathResource(SHIPPED).getContentAsString(StandardCharsets.UTF_8);
        for (String lower : new String[] {"MEDIUM", "LOW"}) {
            Path file = folder.resolve(lower + ".yaml");
            String changed = shipped.replace("minimum_risk: HIGH", "minimum_risk: " + lower);
            assertThat(changed).isNotEqualTo(shipped);
            Files.writeString(file, changed);
            String location = file.toUri().toString();

            assertThat(load(location, TrademarkNoiseProperties.OFF).minimumRisk()).isEqualTo(RiskLevel.valueOf(lower));
            assertThatThrownBy(() -> load(location, ON)).isInstanceOf(IllegalStateException.class).hasMessageContaining("minimum_risk " + lower);
        }
    }
}
