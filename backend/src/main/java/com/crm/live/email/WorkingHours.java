package com.crm.live.email;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * When a company works: between two times of day, on chosen weekdays, in the company's own time
 * zone. Days are a bit mask, Monday = 1, Tuesday = 2 ... Sunday = 64. Notification emails go out only
 * inside these hours, and SLA clocks only run inside them.
 */
public record WorkingHours(ZoneId zone, int startMinute, int endMinute, int days) {

    public static final int MONDAY_TO_SATURDAY = 63;
    /** Ten years of days: far beyond any SLA, and a guard against a loop that never ends. */
    private static final int MAX_DAYS = 3660;

    public static WorkingHours of(JdbcTemplate jdbc, int tenantId) {
        return jdbc.queryForObject("SELECT timezone, workday_start_minute, workday_end_minute, work_days FROM tenants WHERE id = ?",
                (rs, i) -> new WorkingHours(ZoneId.of(rs.getString("timezone")), rs.getInt("workday_start_minute"),
                        rs.getInt("workday_end_minute"), rs.getInt("work_days")),
                tenantId);
    }

    public boolean isOpen(Instant at) {
        ZonedDateTime local = at.atZone(zone);
        int minute = local.getHour() * 60 + local.getMinute();
        return worksOn(local.getDayOfWeek()) && minute >= startMinute && minute < endMinute;
    }

    public boolean worksOn(DayOfWeek day) {
        return (days & bit(day)) != 0;
    }

    public static int bit(DayOfWeek day) {
        return 1 << (day.getValue() - 1);
    }

    /**
     * The moment {@code minutes} of working time after {@code start}. "2 working hours" from Friday
     * 18:00 with a 9:00-19:00 Monday-Saturday week is Saturday 10:00; from Saturday 18:30 it is Monday
     * 10:30.
     */
    public Instant plusWorkingMinutes(Instant start, long minutes) {
        long left = Math.max(0, minutes);
        LocalDate day = start.atZone(zone).toLocalDate();
        for (int i = 0; i < MAX_DAYS; i++, day = day.plusDays(1)) {
            if (!worksOn(day.getDayOfWeek())) {
                continue;
            }
            Instant open = at(day, startMinute);
            Instant close = at(day, endMinute);
            Instant from = start.isAfter(open) ? start : open;
            if (from.isBefore(close)) {
                long available = Duration.between(from, close).toMinutes();
                if (left <= available) {
                    return from.plus(Duration.ofMinutes(left));
                }
                left -= available;
            }
        }
        throw new IllegalStateException("No working time found; check the company's working days");
    }

    /** Working minutes between two moments (0 if {@code to} is not after {@code from}). */
    public long workingMinutesBetween(Instant from, Instant to) {
        long total = 0;
        LocalDate day = from.atZone(zone).toLocalDate();
        LocalDate last = to.atZone(zone).toLocalDate();
        for (int i = 0; i < MAX_DAYS && !day.isAfter(last); i++, day = day.plusDays(1)) {
            if (!worksOn(day.getDayOfWeek())) {
                continue;
            }
            Instant open = max(at(day, startMinute), from);
            Instant close = min(at(day, endMinute), to);
            if (open.isBefore(close)) {
                total += Duration.between(open, close).toMinutes();
            }
        }
        return total;
    }

    /** A time of day on a date; minute 1440 is the next midnight. */
    private Instant at(LocalDate day, int minute) {
        return day.atStartOfDay(zone).plusMinutes(minute).toInstant();
    }

    private static Instant max(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}
