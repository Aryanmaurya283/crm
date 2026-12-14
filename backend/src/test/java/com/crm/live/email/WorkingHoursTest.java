package com.crm.live.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/** SLA deadlines in working time: 9:00-19:00, Monday to Saturday, India. */
class WorkingHoursTest {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private final WorkingHours hours = new WorkingHours(INDIA, 9 * 60, 19 * 60, WorkingHours.MONDAY_TO_SATURDAY);

    private static Instant at(String local) {
        return LocalDateTime.parse(local).atZone(INDIA).toInstant();
    }

    @Test
    void addsTimeWithinTheSameDay() {
        // 2026-11-23 is a Monday
        assertThat(hours.plusWorkingMinutes(at("2026-11-23T10:00"), 120)).isEqualTo(at("2026-11-23T12:00"));
    }

    @Test
    void carriesOverToTheNextWorkingDay() {
        assertThat(hours.plusWorkingMinutes(at("2026-11-23T18:00"), 120)).isEqualTo(at("2026-11-24T10:00"));
    }

    @Test
    void skipsSundayAndStartsAtOpeningTime() {
        assertThat(hours.plusWorkingMinutes(at("2026-11-28T18:30"), 120)).isEqualTo(at("2026-11-30T10:30"));
        assertThat(hours.plusWorkingMinutes(at("2026-11-29T15:00"), 60)).isEqualTo(at("2026-11-30T10:00"));
        assertThat(hours.plusWorkingMinutes(at("2026-11-23T06:00"), 30)).isEqualTo(at("2026-11-23T09:30"));
    }

    @Test
    void countsOnlyWorkingMinutesBetweenTwoMoments() {
        assertThat(hours.workingMinutesBetween(at("2026-11-23T18:00"), at("2026-11-24T10:00"))).isEqualTo(120);
        assertThat(hours.workingMinutesBetween(at("2026-11-28T18:00"), at("2026-11-30T09:00"))).isEqualTo(60);
        assertThat(hours.workingMinutesBetween(at("2026-11-24T10:00"), at("2026-11-23T10:00"))).isZero();
    }

    @Test
    void roundTheClockCompaniesCountEveryMinute() {
        WorkingHours always = new WorkingHours(INDIA, 0, 1440, 127);
        assertThat(always.plusWorkingMinutes(at("2026-11-29T23:30"), 60)).isEqualTo(at("2026-11-30T00:30"));
    }
}
