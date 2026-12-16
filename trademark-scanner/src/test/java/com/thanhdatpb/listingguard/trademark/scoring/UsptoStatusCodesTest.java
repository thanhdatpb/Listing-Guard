package com.thanhdatpb.listingguard.trademark.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UsptoStatusCodesTest {

    private final UsptoStatusCodes statuses = new UsptoStatusCodes();

    @Test
    void deadCodesAreDead() {
        assertThat(statuses.status("400")).isEqualTo(UsptoStatusCodes.Status.DEAD);
    }

    @Test
    void registeredAndIndifferentCodesAreLive() {
        assertThat(statuses.status("624")).isEqualTo(UsptoStatusCodes.Status.LIVE);
        assertThat(statuses.status("000")).isEqualTo(UsptoStatusCodes.Status.LIVE);
    }

    @Test
    void unknownCodesDefaultToLiveForRisk() {
        assertThat(statuses.status("999")).isEqualTo(UsptoStatusCodes.Status.LIVE);
        assertThat(statuses.status(null)).isEqualTo(UsptoStatusCodes.Status.LIVE);
    }
}
