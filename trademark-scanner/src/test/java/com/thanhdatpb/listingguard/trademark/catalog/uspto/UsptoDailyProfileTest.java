package com.thanhdatpb.listingguard.trademark.catalog.uspto;

import static com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoTestXml.caseFileOn;
import static com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoTestXml.file;
import static com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoTestXml.source;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a daily file holds, counted by event for the classes of the filters (synthetic XML, invented marks). */
class UsptoDailyProfileTest {

    private final UsptoStatusMap map = UsptoTestXml.statusMap();
    private final UsptoConvertFilters filters = UsptoConvertFilters.loadClasspath(
            "uspto/uspto-convert-filters-2026-11.yaml");

    @Test
    void countsTheEventsOfTheClassesOfTheFiltersAndNothingElse() throws IOException {
        UsptoDailyProfile.Profile profile = UsptoDailyProfile.profile(List.of(source("apc261110.xml", file(
                caseFileOn("97000001", "20261110", "Zorvex", "4000", "630", "025"),   // a new application
                caseFileOn("97000002", "20261110", "Brask", "4000", "700", "025"),    // just registered
                caseFileOn("97000003", "20261110", "Quill", "4000", "800", "009"),    // renewed
                caseFileOn("97000004", "20261110", "Marlow", "4000", "710", "014"),   // cancelled
                caseFileOn("97000005", "20261110", "Tessel", "4000", "900", "020"),   // expired
                caseFileOn("97000006", "20261110", "Corva", "4000", "701", "028"),    // section 8 accepted
                caseFileOn("97000007", "20261110", "Flint", "4000", "686", "021"),    // pending, not new
                caseFileOn("97000008", "20261110", "Wave", "4000", "999", "016"),     // a code the map does not list
                caseFileOn("97000009", "20261110", "Silvermoor", "4000", "700", "003")))), // a class nobody watches
                map, filters, false);

        assertThat(profile.records()).isEqualTo(9);
        assertThat(profile.inScope()).isEqualTo(8);
        assertThat(profile.byEvent()).containsExactlyInAnyOrderEntriesOf(Map.of(
                UsptoDailyProfile.NEW_APPLICATION, 1L, UsptoDailyProfile.GRANTED, 1L, UsptoDailyProfile.RENEWED, 1L,
                UsptoDailyProfile.ENDED, 2L, UsptoDailyProfile.REGISTERED_OTHER, 1L, UsptoDailyProfile.PENDING_OTHER, 1L,
                UsptoDailyProfile.UNMAPPED, 1L));
        assertThat(profile.unmappedCodes()).containsExactly(Map.entry("999", 1L));
        assertThat(profile.byStatusCode()).containsEntry("700", 1L).containsEntry("800", 1L).doesNotContainKey("003");
        assertThat(profile.files()).singleElement().satisfies(f -> {
            assertThat(f.versionNo()).isEqualTo("2.0");
            assertThat(f.records()).isEqualTo(9);
            assertThat(f.sha256()).hasSize(64);
        });
        assertThat(profile.toString()).as("no mark and no serial number in the result").doesNotContain("Zorvex")
                .doesNotContain("97000001");
    }

    @Test
    void countsASerialNumberThatAppearsTwiceInOneFileAndARecordWithoutADate() throws IOException {
        UsptoDailyProfile.Profile profile = UsptoDailyProfile.profile(List.of(
                source("apc261110.xml", file(
                        caseFileOn("97100001", "20261110", "Zorvex", "4000", "700", "025"),
                        caseFileOn("97100001", "20261110", "Zorvex", "4000", "800", "025"),
                        caseFileOn("97100002", null, "Brask", "4000", "700", "025"))),
                source("apc261111.xml", file(
                        caseFileOn("97100001", "20261111", "Zorvex", "4000", "710", "025")))), map, filters, false);

        assertThat(profile.records()).isEqualTo(4);
        assertThat(profile.duplicateSerials()).as("a repeat inside one file; the same serial number in two files is normal")
                .isEqualTo(1);
        assertThat(profile.missingTransactionDate()).isEqualTo(1);
        assertThat(profile.files()).hasSize(2);
    }
}
