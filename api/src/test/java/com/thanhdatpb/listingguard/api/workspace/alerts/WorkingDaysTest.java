package com.thanhdatpb.listingguard.api.workspace.alerts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkingDaysTest {

    private final WorkingDays days = new WorkingDays(ZoneId.of("Asia/Ho_Chi_Minh"), Set.of(LocalDate.of(2027, 3, 3)));

    private static Instant at(String utc) {
        return Instant.parse(utc);
    }

    @Test
    void weekendsAndHolidaysAreNotCounted() {
        // Friday 26 February, 08:00 at UTC+7
        Instant friday = at("2027-02-26T01:00:00Z");
        assertThat(days.elapsed(friday, at("2027-02-28T01:00:00Z"))).isZero();
        assertThat(days.elapsed(friday, at("2027-03-01T01:00:00Z"))).isEqualTo(1);
        assertThat(days.elapsed(friday, at("2027-03-04T01:00:00Z"))).as("Wednesday is a holiday").isEqualTo(3);
        assertThat(days.olderThan(friday, at("2027-03-02T01:00:00Z"), 2)).isFalse();
        assertThat(days.olderThan(friday, at("2027-03-04T01:00:00Z"), 2)).isTrue();
    }

    @Test
    void theDayIsTheDayOfTheConsole() {
        // 18:00 UTC on Monday is Tuesday at UTC+7
        assertThat(days.day(at("2027-03-01T18:00:00Z"))).isEqualTo(LocalDate.of(2027, 3, 2));
    }

    @Test
    void theSettingsRefuseWhatTheyCannotRead() {
        assertThatThrownBy(() -> settings("project", List.of("1/1/2027"))).hasMessageContaining("yyyy-MM-dd");
        assertThatThrownBy(() -> settings("both", List.of())).hasMessageContaining("legacy or project");
        assertThat(settings("PROJECT", List.of("2027-01-01", " ")).holidayDays()).containsExactly(LocalDate.of(2027, 1, 1));
        assertThat(settings(null, null).byProject()).isFalse();
    }

    private static ProjectAlertProperties settings(String mode, List<String> holidays) {
        return new ProjectAlertProperties(mode, false, 20, "0 0 8 * * *", holidays, 2, 5);
    }
}
