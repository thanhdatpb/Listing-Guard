package com.thanhdatpb.listingguard.api.trademark.watchlist;

import com.thanhdatpb.listingguard.api.trademark.TrademarkNoiseProperties;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;

/** Loads the watchlist settings (ADR-031) at start-up: a file that cannot be read or parsed stops the application. */
@Configuration
@EnableConfigurationProperties(WatchlistProperties.class)
public class WatchlistConfig {

    @Bean
    WatchlistSettings watchlistSettings(WatchlistProperties properties, ResourceLoader resources, TrademarkNoiseProperties noise) {
        WatchlistSettings settings;
        try {
            settings = WatchlistSettings.parse(resources.getResource(properties.settings()).getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new TrademarkRulesetException("Cannot read the watchlist settings " + properties.settings(), e);
        } catch (TrademarkRulesetException e) {
            throw new TrademarkRulesetException("Watchlist settings " + properties.settings() + ": " + e.getMessage(), e);
        }
        // ADR-082 §1.2: with noise reduction the watchlist is the hard stop that is left, so nothing may report it lower than HIGH
        if (noise.enabled() && settings.minimumRisk() != RiskLevel.HIGH) {
            throw new IllegalStateException("listing-guard.trademark.noise-reduction.enabled is true, but the watchlist settings "
                    + properties.settings() + " set minimum_risk " + settings.minimumRisk() + ". With noise reduction a watchlist finding is always HIGH: "
                    + "set minimum_risk: HIGH (as a new version of the file) or turn noise reduction off.");
        }
        return settings;
    }
}
