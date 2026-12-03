package com.thanhdatpb.listingguard.api.workspace.page;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * How often a person may test unsaved text (ADR-068 §4a): at most {@code check-per-minute} tests in a minute, counted for the console account in a
 * window that opens with its first test. A test of 65 listings (a whole set) is one. The count lives in this process: with more than one server each
 * would allow the number, which is a bound and not a quota; the limit is there to keep a field that is left again and again from becoming a load.
 */
@Component
@ListingPageEnabled
public class DraftCheckLimiter {

    /** Too many tests: try again in {@code retryAfterSeconds}. */
    public static final class Limited extends RuntimeException {

        private final long retryAfterSeconds;

        public Limited(long retryAfterSeconds) {
            super("Too many tests of unsaved text");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    private record Window(long openedAt, int used, long lastAt) {
    }

    private static final long WINDOW_MILLIS = 60_000;

    private final Map<UUID, Window> windows = new ConcurrentHashMap<>();
    private final int perMinute;
    private final Clock clock;

    public DraftCheckLimiter(ListingPageProperties properties, Clock clock) {
        this.perMinute = properties.checkPerMinute();
        this.clock = clock;
    }

    /** Counts one test of the account, or throws {@link Limited}. */
    public void take(UUID accountId) {
        take(accountId, perMinute, 0);
    }

    /**
     * Counts one test of the account against another ceiling and with a least gap since the last one that was counted (the live check of the Workbench asks 60 a
     * minute, at least a second apart: ADR-081 Đã quyết 5). It is the same window and the same count as {@link #take(UUID)}: a person uses one page at a time. A test that
     * comes too soon, or finds the window full, is not counted.
     *
     * @throws Limited too many tests, or this one came sooner than {@code minGapMillis} after the last
     */
    public void take(UUID accountId, int ceiling, long minGapMillis) {
        long now = clock.millis();
        Window[] result = new Window[1];
        long[] wait = new long[1];
        windows.compute(accountId, (id, window) -> {
            boolean open = window != null && now - window.openedAt() < WINDOW_MILLIS;
            if (open && minGapMillis > 0 && now - window.lastAt() < minGapMillis) {
                wait[0] = minGapMillis - (now - window.lastAt());
                return window;
            }
            Window next = open ? new Window(window.openedAt(), window.used() + 1, now) : new Window(now, 1, now);
            result[0] = next;
            // a window that is full keeps its count: the rejected test is not counted
            return next.used() > ceiling ? window : next;
        });
        if (wait[0] > 0) {
            throw new Limited(Math.max(1, (wait[0] + 999) / 1000));
        }
        if (result[0].used() > ceiling) {
            throw new Limited(Math.max(1, (WINDOW_MILLIS - (now - result[0].openedAt()) + 999) / 1000));
        }
        if (windows.size() > 10_000) {
            windows.entrySet().removeIf(e -> now - e.getValue().openedAt() >= WINDOW_MILLIS);
        }
    }
}
