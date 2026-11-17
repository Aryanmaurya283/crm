package com.crm.live.email;

import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Finds follow-ups that have just become overdue and, for each, emails its assignee and puts an
 * "overdue" item on the live feed. Runs every minute across all companies.
 *
 * <ul>
 *   <li><b>Exactly one alert per deadline:</b> the task is stamped {@code overdue_notified_at} in the
 *       same transaction that queues the email. Completing it stops alerts; moving the due time
 *       clears the stamp, so the new deadline gets its own alert.</li>
 *   <li><b>Cheap:</b> it reads a partial index that holds only open, not-yet-announced tasks.</li>
 *   <li><b>Safe with several app instances:</b> rows are claimed with {@code FOR UPDATE SKIP LOCKED}.</li>
 *   <li><b>No email floods:</b> a task that was already more than {@code overdue-max-age} late when first
 *       noticed (imported history, or the job was down for days) is marked without an email.
 *       Deactivated users and suspended companies get no email either.</li>
 * </ul>
 */
@Component
public class OverdueFollowUps {

    private static final int BATCH = 200;
    private static final DateTimeFormatter DUE = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final EmailOutbox outbox;
    private final EventLog events;
    private final Duration maxAge;
    private final String publicUrl;

    public OverdueFollowUps(JdbcTemplate jdbc, TransactionTemplate tx, EmailOutbox outbox, EventLog events,
                            @Value("${app.notifications.overdue-max-age:7d}") Duration maxAge,
                            @Value("${app.public-url}") String publicUrl) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.outbox = outbox;
        this.events = events;
        this.maxAge = maxAge;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    @Scheduled(fixedDelayString = "${app.notifications.overdue-check-interval:60s}", initialDelayString = "20s")
    public void scheduled() {
        run();
    }

    /** Processes everything that is overdue now; returns how many follow-ups were announced. */
    public int run() {
        int total = 0;
        int batch;
        do {
            Integer n = tx.execute(status -> processBatch());
            batch = n == null ? 0 : n;
            total += batch;
        } while (batch == BATCH);
        return total;
    }

    private record Overdue(long id, int tenantId, long assigneeId, String title, Instant dueAt, Long dealId,
                           Long accountId, Long contactId) {}

    private record Recipient(String email, String name, boolean reachable, String timezone, String locale,
                             String company, String about) {}

    private int processBatch() {
        List<Overdue> due = jdbc.query("""
                WITH due AS (
                    SELECT id FROM tasks
                    WHERE completed_at IS NULL AND overdue_notified_at IS NULL AND deleted_at IS NULL AND due_at < now()
                    ORDER BY due_at LIMIT ? FOR UPDATE SKIP LOCKED)
                UPDATE tasks t SET overdue_notified_at = now() FROM due WHERE t.id = due.id
                RETURNING t.id, t.tenant_id, t.assignee_id, t.title, t.due_at, t.deal_id, t.account_id, t.contact_id
                """,
                (rs, i) -> new Overdue(rs.getLong("id"), rs.getInt("tenant_id"), rs.getLong("assignee_id"),
                        rs.getString("title"), rs.getTimestamp("due_at").toInstant(), (Long) rs.getObject("deal_id"),
                        (Long) rs.getObject("account_id"), (Long) rs.getObject("contact_id")),
                BATCH);
        Instant tooOld = Instant.now().minus(maxAge);
        for (Overdue task : due) {
            Recipient to = recipient(task);
            boolean email = to.reachable() && task.dueAt().isAfter(tooOld);
            if (email) {
                outbox.enqueue(task.tenantId(), task.assigneeId(), to.email(), "Overdue follow-up: " + task.title(),
                        body(task, to), "task-overdue:" + task.id() + ":" + task.dueAt().getEpochSecond());
            }
            events.recordFor(task.tenantId(), EventType.TASK_OVERDUE, EntityType.TASK, task.id(), null,
                    Map.of("title", task.title(), "assigneeId", task.assigneeId(), "emailed", email));
        }
        return due.size();
    }

    private Recipient recipient(Overdue task) {
        return jdbc.queryForObject("""
                SELECT u.email, u.name, u.active AND tn.active AS reachable, tn.timezone, tn.locale, tn.name AS company,
                       coalesce(d.title, a.name, trim(c.first_name || ' ' || coalesce(c.last_name, ''))) AS about,
                       CASE WHEN d.id IS NOT NULL THEN da.name END AS deal_account
                FROM users u
                JOIN tenants tn ON tn.id = u.tenant_id
                LEFT JOIN deals d ON d.id = ?
                LEFT JOIN accounts da ON da.id = d.account_id
                LEFT JOIN accounts a ON a.id = ?
                LEFT JOIN contacts c ON c.id = ?
                WHERE u.id = ?
                """,
                (rs, i) -> {
                    String about = rs.getString("about");
                    String dealAccount = rs.getString("deal_account");
                    return new Recipient(rs.getString("email"), rs.getString("name"), rs.getBoolean("reachable"),
                            rs.getString("timezone"), rs.getString("locale"), rs.getString("company"),
                            about != null && dealAccount != null ? about + " (" + dealAccount + ")" : about);
                },
                task.dealId(), task.accountId(), task.contactId(), task.assigneeId());
    }

    /** Plain text: readable in every mail client, never blocked as "suspicious HTML". Times are in the company's zone. */
    private String body(Overdue task, Recipient to) {
        ZoneId zone = ZoneId.of(to.timezone());
        String due = task.dueAt().atZone(zone).format(DUE.withLocale(Locale.forLanguageTag(to.locale())));
        List<String> lines = new ArrayList<>(List.of(
                "Hi " + to.name().split(" ")[0] + ",",
                "",
                "This follow-up is now overdue:",
                "",
                "  " + EmailOutbox.oneLine(task.title(), 255),
                "  Due: " + due + " (" + zone.getId() + ")"));
        if (to.about() != null) {
            lines.add("  About: " + to.about());
        }
        lines.addAll(List.of(
                "",
                "Open it: " + publicUrl + "/tasks/" + task.id(),
                "",
                "You get this email because the follow-up is assigned to you in Pipewise (" + to.company() + ")."));
        return String.join("\n", lines);
    }
}
