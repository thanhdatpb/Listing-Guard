package com.thanhdatpb.listingguard.api.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** ADR-133: what the sidecar says it leaves out is asked at most once a minute, and an answer that does not come keeps the last one. */
class SidecarEnginesTest {

    private SidecarState answer = SidecarState.OFF;
    private int asked;
    private Instant now = Instant.parse("2026-12-25T00:00:00Z");

    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    private final PictureLooker looker = new PictureLooker() {
        @Override
        public SidecarState state() {
            asked++;
            return answer;
        }

        @Override
        public LookReading look(byte[] image) {
            throw new AssertionError("only the state is asked");
        }
    };

    @Test
    void anAnswerIsKeptForAMinuteAndAnUnansweredQuestionKeepsIt() {
        SidecarEngines engines = new SidecarEngines(looker, clock);
        assertThat(engines.looksOff()).isTrue();
        answer = SidecarState.READY;
        assertThat(engines.looksOff()).as("asked less than a minute ago").isTrue();
        assertThat(asked).isEqualTo(1);

        now = now.plus(SidecarEngines.FRESH);
        assertThat(engines.looksOff()).isFalse();

        answer = SidecarState.NOT_READY;
        now = now.plus(SidecarEngines.FRESH);
        assertThat(engines.looksOff()).as("loading or down: what was known").isFalse();
        answer = SidecarState.OFF;
        now = now.plus(SidecarEngines.FRESH);
        assertThat(engines.looksOff()).isTrue();
        answer = SidecarState.NOT_READY;
        now = now.plus(SidecarEngines.FRESH);
        assertThat(engines.looksOff()).isTrue();
        assertThat(asked).isEqualTo(5);
    }
}
