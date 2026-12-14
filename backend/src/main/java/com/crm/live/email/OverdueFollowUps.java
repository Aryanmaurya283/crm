package com.crm.live.email;

import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Every minute, across all companies: notices follow-ups that are about to be due or have just become
 * overdue, plans an email for each (sent by {@link FollowUpEmails} within working hours, the overdue
 * one {@code overdue-grace} after the due time), and puts an "overdue" item on the live feed straight away.
 *
 * <ul>
 *   <li><b>Exactly once per deadline:</b> a follow-up is stamped {@code due_soon_notified_at} /
 *       {@code overdue_notified_at} in the same transaction that plans its email. Moving the due time
 *       clears the stamps, so the new deadline gets its own emails.</li>
 *   <li><b>Cheap:</b> it reads a partial index that holds only open, not-yet-announced follow-ups.</li>
 *   <li><b>Safe with several app instances:</b> rows are claimed with {@code FOR UPDATE SKIP LOCKED}.</li>
 *   <li><b>No email floods:</b> a follow-up already more than {@code overdue-max-age} late when first
 *       noticed (imported history, or the job was down for days) is marked without any email. No "due
 *       soon" notice is sent for a follow-up created when it was already that close to its due time.</li>
 * </ul>
 */
@Component
public class OverdueFollowUps {

    private static final int BATCH = 200;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final EventLog events;
    private final FollowUpEmails emails;
    private final Duration maxAge;
    private final Duration dueSoonLead;
    private final Duration grace;

    public OverdueFollowUps(JdbcTemplate jdbc, TransactionTemplate tx, EventLog events, FollowUpEmails emails,
                            @Value("${app.notifications.overdue-max-age:7d}") Duration maxAge,
                            @Value("${app.notifications.due-soon-lead:30m}") Duration dueSoonLead,
                            @Value("${app.notifications.overdue-grace:5m}") Duration grace) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.events = events;
        this.emails = emails;
        this.maxAge = maxAge;
        this.dueSoonLead = dueSoonLead;
        this.grace = grace;
    }

    @Scheduled(fixedDelayString = "${app.notifications.overdue-check-interval:60s}", initialDelayString = "20s")
    public void scheduled() {
        run();
    }

    /** Notices what is due soon or overdue now and sends what is due; returns how many follow-ups became overdue. */
    public int run() {
        int overdue = repeat(this::overdueBatch);
        if (!dueSoonLead.isZero()) {
            repeat(this::dueSoonBatch);
        }
        emails.sendDue();
        return overdue;
    }

    private int repeat(java.util.function.IntSupplier batch) {
        int total = 0;
        int n;
        do {
            Integer done = tx.execute(status -> batch.getAsInt());
            n = done == null ? 0 : done;
            total += n;
        } while (n == BATCH);
        return total;
    }

    private record Overdue(long id, int tenantId, long assigneeId, String title, Instant dueAt, int emailsSent) {}

    private int overdueBatch() {
        List<Overdue> due = jdbc.query("""
                WITH due AS (
                    SELECT id FROM tasks
                    WHERE completed_at IS NULL AND overdue_notified_at IS NULL AND deleted_at IS NULL AND due_at < now()
                    ORDER BY due_at LIMIT ? FOR UPDATE SKIP LOCKED)
                UPDATE tasks t SET overdue_notified_at = now() FROM due WHERE t.id = due.id
                RETURNING t.id, t.tenant_id, t.assignee_id, t.title, t.due_at, t.emails_sent
                """,
                (rs, i) -> new Overdue(rs.getLong("id"), rs.getInt("tenant_id"), rs.getLong("assignee_id"),
                        rs.getString("title"), rs.getTimestamp("due_at").toInstant(), rs.getInt("emails_sent")),
                BATCH);
        Instant tooOld = Instant.now().minus(maxAge);
        for (Overdue task : due) {
            boolean email = reachable(task.assigneeId()) && task.dueAt().isAfter(tooOld);
            if (!email) {
                // Also drops a "due soon" notice still waiting for working hours
                jdbc.update("UPDATE tasks SET next_email_at = NULL WHERE id = ?", task.id());
            } else if (task.emailsSent() == 0) {
                // The alert goes a few minutes after the due time, giving a follow-up just being finished the
                // chance to be marked done. A "due soon" notice still waiting keeps its place; it goes out as the alert.
                jdbc.update("""
                        UPDATE tasks SET next_email_at = coalesce(next_email_at, greatest(now(), due_at + make_interval(secs => ?)))
                        WHERE id = ?
                        """, grace.toSeconds(), task.id());
            }
            events.recordFor(task.tenantId(), EventType.TASK_OVERDUE, EntityType.TASK, task.id(), null,
                    Map.of("title", task.title(), "assigneeId", task.assigneeId(), "emailed", email));
        }
        return due.size();
    }

    private int dueSoonBatch() {
        return jdbc.update("""
                WITH soon AS (
                    SELECT id FROM tasks
                    WHERE completed_at IS NULL AND overdue_notified_at IS NULL AND due_soon_notified_at IS NULL
                      AND deleted_at IS NULL AND due_at >= now() AND due_at <= now() + make_interval(secs => ?)
                    ORDER BY due_at LIMIT ? FOR UPDATE SKIP LOCKED)
                UPDATE tasks t SET due_soon_notified_at = now(),
                       next_email_at = CASE WHEN t.created_at <= t.due_at - make_interval(secs => ?) THEN now()
                                            ELSE t.next_email_at END
                FROM soon WHERE t.id = soon.id
                """, dueSoonLead.toSeconds(), BATCH, dueSoonLead.toSeconds());
    }

    private boolean reachable(long userId) {
        Boolean ok = jdbc.queryForObject(
                "SELECT u.active AND tn.active FROM users u JOIN tenants tn ON tn.id = u.tenant_id WHERE u.id = ?",
                Boolean.class, userId);
        return Boolean.TRUE.equals(ok);
    }
}
