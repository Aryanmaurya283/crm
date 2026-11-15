package com.crm.live;

import com.crm.domain.Notification;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Once a minute, tells owners about follow-ups that have just become overdue.
 *
 * <p>Claiming and reading happen in one statement ({@code UPDATE … RETURNING}), so each follow-up is
 * announced exactly once, even if several backend instances run this job at the same moment.
 */
@Component
public class OverdueFollowUpJob {

    private record Due(long id, long userId, long clientId, String clientName, String title) {}

    private final JdbcTemplate jdbc;
    private final NotificationService notifications;

    public OverdueFollowUpJob(JdbcTemplate jdbc, NotificationService notifications) {
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    @Scheduled(fixedDelayString = "${app.notifications.overdue-check-ms:60000}", initialDelay = 10_000)
    @Transactional
    public void notifyNewlyOverdue() {
        List<Due> due = jdbc.query("""
                WITH claimed AS (
                    UPDATE follow_ups SET overdue_notified = TRUE
                    WHERE done = FALSE AND overdue_notified = FALSE AND due_at < now()
                    RETURNING id, user_id, client_id, title
                )
                SELECT claimed.*, c.name AS client_name FROM claimed JOIN clients c ON c.id = claimed.client_id
                """,
                (rs, i) -> new Due(rs.getLong("id"), rs.getLong("user_id"), rs.getLong("client_id"),
                        rs.getString("client_name"), rs.getString("title")));
        for (Due d : due) {
            notifications.notify(d.userId(), Notification.Type.FOLLOW_UP_OVERDUE,
                    "Follow-up overdue: " + d.clientName(), d.title(), "/clients/" + d.clientId());
        }
    }
}
