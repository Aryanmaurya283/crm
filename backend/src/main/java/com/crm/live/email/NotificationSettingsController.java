package com.crm.live.email;

import com.crm.identity.security.CurrentUser;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.tenancy.TenantContext;
import com.crm.shared.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.DayOfWeek;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The email rules people can change: the company's working hours (admins), and which follow-up
 * emails each person wants for themselves. The cadence (reminder interval, how many, escalation) is
 * server configuration, shown here so the screens can explain it.
 */
@RestController
@Transactional
public class NotificationSettingsController {

    private static final String TIME = "^([01]\\d|2[0-3]):[0-5]\\d$|^24:00$";

    private final JdbcTemplate jdbc;
    private final EventLog events;
    private final Duration interval;
    private final int maxReminders;
    private final boolean escalate;
    private final Duration dueSoonLead;
    private final Duration grace;
    private final Duration escalateAfter;

    public NotificationSettingsController(JdbcTemplate jdbc, EventLog events,
                                          @Value("${app.notifications.reminder-interval:1h}") Duration interval,
                                          @Value("${app.notifications.max-reminders:1}") int maxReminders,
                                          @Value("${app.notifications.escalate-to-manager:true}") boolean escalate,
                                          @Value("${app.notifications.due-soon-lead:30m}") Duration dueSoonLead,
                                          @Value("${app.notifications.overdue-grace:5m}") Duration grace,
                                          @Value("${app.notifications.escalate-after:2h}") Duration escalateAfter) {
        this.jdbc = jdbc;
        this.events = events;
        this.interval = interval;
        this.maxReminders = maxReminders;
        this.escalate = escalate;
        this.dueSoonLead = dueSoonLead;
        this.grace = grace;
        this.escalateAfter = escalateAfter;
    }

    /** Working days use ISO numbers, 1 = Monday ... 7 = Sunday. */
    public record NotificationSettings(String workdayStart, String workdayEnd, List<Integer> workDays, String timezone,
                                       long reminderIntervalMinutes, int maxReminders, boolean escalateToManager,
                                       long dueSoonMinutes, long overdueGraceMinutes, long escalateAfterMinutes,
                                       boolean newLeadAlerts) {}

    public record UpdateWorkingHours(@NotNull @Pattern(regexp = TIME) String workdayStart,
                                     @NotNull @Pattern(regexp = TIME) String workdayEnd,
                                     @NotEmpty List<@NotNull Integer> workDays,
                                     Boolean newLeadAlerts) {}

    /** Leaving a field out keeps its current value. */
    public record EmailPreferences(Boolean dueSoon, Boolean reminders, Boolean newLeads) {}

    @GetMapping("/api/v1/settings/notifications")
    @Transactional(readOnly = true)
    public NotificationSettings get() {
        return jdbc.queryForObject("""
                SELECT workday_start_minute, workday_end_minute, work_days, timezone, new_lead_alerts FROM tenants WHERE id = ?
                """,
                (rs, i) -> {
                    int days = rs.getInt("work_days");
                    return new NotificationSettings(time(rs.getInt("workday_start_minute")), time(rs.getInt("workday_end_minute")),
                            Arrays.stream(DayOfWeek.values()).filter(d -> (days & WorkingHours.bit(d)) != 0)
                                    .map(DayOfWeek::getValue).toList(),
                            rs.getString("timezone"), interval.toMinutes(), maxReminders, escalate, dueSoonLead.toMinutes(),
                            grace.toMinutes(), escalateAfter.toMinutes(), rs.getBoolean("new_lead_alerts"));
                },
                TenantContext.require());
    }

    @PutMapping("/api/v1/settings/notifications")
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    public NotificationSettings update(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody UpdateWorkingHours req) {
        int start = minutes(req.workdayStart());
        int end = minutes(req.workdayEnd());
        if (end <= start) {
            throw ApiException.badRequest("BAD_HOURS", "The working day must end after it starts.");
        }
        if (start == 24 * 60) {
            throw ApiException.badRequest("BAD_HOURS", "The working day cannot start at 24:00.");
        }
        int days = 0;
        for (int day : req.workDays()) {
            if (day < 1 || day > 7) {
                throw ApiException.badRequest("BAD_DAYS", "Working days are numbered 1 (Monday) to 7 (Sunday).");
            }
            days |= WorkingHours.bit(DayOfWeek.of(day));
        }
        jdbc.update("""
                UPDATE tenants SET workday_start_minute = ?, workday_end_minute = ?, work_days = ?,
                                   new_lead_alerts = coalesce(?, new_lead_alerts)
                WHERE id = ?
                """, start, end, days, req.newLeadAlerts(), TenantContext.require());
        Map<String, Object> audit = new java.util.HashMap<>(Map.of("workingHours", req.workdayStart() + "-" + req.workdayEnd(),
                "workDays", req.workDays()));
        if (req.newLeadAlerts() != null) {
            audit.put("newLeadAlerts", req.newLeadAlerts());
        }
        events.record(EventType.SETTINGS_UPDATED, EntityType.TENANT, (long) TenantContext.require(), me.id(), audit);
        return get();
    }

    @GetMapping("/api/v1/me/email-preferences")
    @Transactional(readOnly = true)
    public EmailPreferences myPreferences(@AuthenticationPrincipal CurrentUser me) {
        return jdbc.queryForObject("SELECT email_due_soon, email_reminders, email_new_leads FROM users WHERE id = ?",
                (rs, i) -> new EmailPreferences(rs.getBoolean("email_due_soon"), rs.getBoolean("email_reminders"),
                        rs.getBoolean("email_new_leads")), me.id());
    }

    @PutMapping("/api/v1/me/email-preferences")
    public EmailPreferences updateMyPreferences(@AuthenticationPrincipal CurrentUser me, @RequestBody EmailPreferences req) {
        jdbc.update("""
                UPDATE users SET email_due_soon = coalesce(?, email_due_soon), email_reminders = coalesce(?, email_reminders),
                                 email_new_leads = coalesce(?, email_new_leads)
                WHERE id = ?
                """, req.dueSoon(), req.reminders(), req.newLeads(), me.id());
        return myPreferences(me);
    }

    private static String time(int minutes) {
        return "%02d:%02d".formatted(minutes / 60, minutes % 60);
    }

    private static int minutes(String time) {
        String[] parts = time.split(":");
        return Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]);
    }
}
