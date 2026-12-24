package com.thanhdatpb.listingguard.api.ai;

import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * Whether the AI sidecar says it does not load the object search (ADR-133, {@code AI_SIDECAR_ENGINES}), so that nothing waits for objects or logos. It is asked at
 * most once a minute, so that a screen with many pictures does not ask for each of them. An answer that does not come (the sidecar is loading or down) keeps the
 * last one. Without a sidecar nothing is asked and nothing is off.
 */
@Component
public class SidecarEngines {

    static final Duration FRESH = Duration.ofMinutes(1);

    private final PictureLooker looker;
    private final Clock clock;
    private volatile Answer look = new Answer(false, Instant.MIN);

    private record Answer(boolean off, Instant until) {
    }

    SidecarEngines(PictureLooker looker, Clock clock) {
        this.looker = looker;
        this.clock = clock;
    }

    public boolean looksOff() {
        Answer known = look;
        Instant now = clock.instant();
        if (now.isBefore(known.until())) {
            return known.off();
        }
        SidecarState state = looker.state();
        boolean off = state == SidecarState.OFF || state == SidecarState.NOT_READY && known.off();
        look = new Answer(off, now.plus(FRESH));
        return off;
    }
}
