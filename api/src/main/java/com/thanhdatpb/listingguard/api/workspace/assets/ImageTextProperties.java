package com.thanhdatpb.listingguard.api.workspace.assets;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The reading of the text on pictures (ADR-104). It exists only with the pictures on and an AI sidecar configured.
 *
 * @param pollInterval how long the job waits when there is nothing to read or the sidecar does not answer
 * @param autoStart    whether the job starts with the application
 * @param perMinute    the most readings one person may ask for in a minute
 * @param columns      whether two columns of text are kept one after the other instead of line by line across both (ADR-114); it changes what is kept from
 *                     the next reading on, never a text that is kept already
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.image-text")
public record ImageTextProperties(@DefaultValue("15s") Duration pollInterval, @DefaultValue("true") boolean autoStart, @DefaultValue("5") int perMinute,
                                  @DefaultValue("false") boolean columns) {

    public ImageTextProperties {
        if (pollInterval.isNegative() || pollInterval.isZero() || perMinute < 1) {
            throw new IllegalArgumentException("listing-guard.workspace.image-text: poll-interval must be positive and per-minute at least 1");
        }
    }
}
