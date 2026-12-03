package com.thanhdatpb.listingguard.api.workspace.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** How often a person may test unsaved text (ADR-068 §4a): a number in a minute, for each person, and a rejected test is not counted. */
class DraftCheckLimiterTest {

    /** A clock a test moves. */
    private static final class Moving extends Clock {
        private Instant now = Instant.parse("2026-11-29T10:00:00Z");

        void pass(Duration time) {
            now = now.plus(time);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static ListingPageProperties properties(int perMinute) {
        return new ListingPageProperties(true, perMinute, "(?i)^option.*");
    }

    @Test
    void aPersonMayTestTheConfiguredNumberOfTimesAMinuteAndThenWaits() {
        Moving clock = new Moving();
        DraftCheckLimiter limiter = new DraftCheckLimiter(properties(3), clock);
        UUID person = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            limiter.take(person);
        }
        clock.pass(Duration.ofSeconds(20));
        assertThatThrownBy(() -> limiter.take(person)).isInstanceOfSatisfying(DraftCheckLimiter.Limited.class, e -> assertThat(e.retryAfterSeconds()).isEqualTo(40));
        // refused tests do not push the end of the window away
        clock.pass(Duration.ofSeconds(10));
        assertThatThrownBy(() -> limiter.take(person)).isInstanceOfSatisfying(DraftCheckLimiter.Limited.class, e -> assertThat(e.retryAfterSeconds()).isEqualTo(30));
        clock.pass(Duration.ofSeconds(30));
        limiter.take(person);
    }

    @Test
    void theLimitIsOfEachPerson() {
        DraftCheckLimiter limiter = new DraftCheckLimiter(properties(1), new Moving());
        limiter.take(UUID.randomUUID());
        limiter.take(UUID.randomUUID());
    }

    /** ADR-081, Đã quyết 5: the live check of the Workbench has its own ceiling and a least gap, over the same count. */
    @Test
    void aCeilingOfTheCallerAndALeastGapUseTheSameCount() {
        Moving clock = new Moving();
        DraftCheckLimiter limiter = new DraftCheckLimiter(properties(1), clock);
        UUID person = UUID.randomUUID();
        limiter.take(person, 3, 1000);
        clock.pass(Duration.ofMillis(400));
        assertThatThrownBy(() -> limiter.take(person, 3, 1000)).isInstanceOfSatisfying(DraftCheckLimiter.Limited.class,
                e -> assertThat(e.retryAfterSeconds()).isEqualTo(1));
        // a check refused for the gap is not counted: two more fit under the ceiling of three
        clock.pass(Duration.ofMillis(600));
        limiter.take(person, 3, 1000);
        clock.pass(Duration.ofSeconds(1));
        limiter.take(person, 3, 1000);
        clock.pass(Duration.ofSeconds(1));
        assertThatThrownBy(() -> limiter.take(person, 3, 1000)).isInstanceOf(DraftCheckLimiter.Limited.class);
        // and the button "Test", with its lower ceiling, sees the same window as full
        assertThatThrownBy(() -> limiter.take(person)).isInstanceOf(DraftCheckLimiter.Limited.class);
    }

    @Test
    void theConfigurationIsCheckedWhenItIsRead() {
        assertThatThrownBy(() -> new ListingPageProperties(true, 0, "x")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ListingPageProperties(true, 5, "(")).isInstanceOf(IllegalStateException.class);
        assertThat(new ListingPageProperties(false, 20, "(?i)^\\s*(variations?|options?)\\b.*").checkPerMinute()).isEqualTo(20);
    }
}
