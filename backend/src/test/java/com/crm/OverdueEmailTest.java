package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.live.email.EmailOutbox;
import com.crm.live.email.OverdueFollowUps;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.MailSendException;

class OverdueEmailTest extends SalesTestBase {

    @Autowired OverdueFollowUps overdue;
    @Autowired EmailOutbox outbox;

    @Test
    void anOverdueFollowUpEmailsItsAssigneeExactlyOnce() throws Exception {
        long acme = account(rep, "Acme");
        long deal = deal(rep, "Order", acme);
        long task = task(rep, "Call back Ravi", Instant.now().minus(1, ChronoUnit.HOURS), deal);
        task(rep, "Not due yet", Instant.now().plus(1, ChronoUnit.HOURS), deal);

        assertThat(overdue.run()).isEqualTo(1);
        assertThat(outbox.deliver()).isEqualTo(1);
        assertThat(overdue.run()).isZero();
        assertThat(outbox.deliver()).isZero();

        assertThat(mailer.sent()).hasSize(1);
        RecordingMailer.Sent email = mailer.sent().get(0);
        assertThat(email.to()).isEqualTo("priya@demo.test");
        assertThat(email.subject()).isEqualTo("Overdue follow-up: Call back Ravi");
        assertThat(email.body()).startsWith("Hi Priya,")
                .contains("About: Order (Acme)", "(Asia/Kolkata)", "http://localhost:5173/tasks/" + task);
        assertThat(countEvents("TASK_OVERDUE")).isEqualTo(1);
    }

    @Test
    void completedAndDeletedFollowUpsAreNeverAnnounced() throws Exception {
        long acme = account(rep, "Acme");
        long done = task(rep, "Done", Instant.now().minus(1, ChronoUnit.HOURS), deal(rep, "A", acme));
        long gone = task(rep, "Gone", Instant.now().minus(1, ChronoUnit.HOURS), deal(rep, "B", acme));
        post(rep, "/api/v1/tasks/" + done + "/complete", "").andExpect(status().isOk());
        delete(rep, "/api/v1/tasks/" + gone).andExpect(status().isNoContent());

        assertThat(overdue.run()).isZero();
        assertThat(mailer.sent()).isEmpty();
    }

    @Test
    void anewDeadlineGetsANewAlert() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        long task = task(rep, "Send quote", Instant.now().minus(2, ChronoUnit.HOURS), deal);
        overdue.run();
        put(rep, "/api/v1/tasks/" + task, "{\"version\":%d,\"title\":\"Send quote\",\"dueAt\":\"%s\",\"dealId\":%d}"
                .formatted(version("tasks", task), Instant.now().minus(1, ChronoUnit.MINUTES), deal))
                .andExpect(status().isOk());

        assertThat(overdue.run()).isEqualTo(1);
        outbox.deliver();
        assertThat(mailer.sent()).hasSize(2);
    }

    @Test
    void longForgottenFollowUpsAndDeactivatedPeopleGetNoEmail() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        task(rep, "Ancient", Instant.now().minus(30, ChronoUnit.DAYS), deal);
        long rahulsTask = id(post(manager, "/api/v1/tasks", "{\"title\":\"Rahul's\",\"dueAt\":\"%s\",\"assigneeId\":%d}"
                .formatted(Instant.now().minus(1, ChronoUnit.HOURS), rahul.getId())).andExpect(status().isCreated()));
        put(admin, "/api/v1/users/" + rahul.getId(), "{\"version\":0,\"name\":\"Rahul Rep\",\"role\":\"REP\",\"active\":false}")
                .andExpect(status().isOk());

        assertThat(overdue.run()).isEqualTo(2);
        outbox.deliver();
        assertThat(mailer.sent()).isEmpty();
        // Still marked, so they are not reconsidered every minute forever
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks WHERE overdue_notified_at IS NULL", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT payload->>'emailed' FROM events WHERE type = 'TASK_OVERDUE' AND entity_id = ?",
                String.class, rahulsTask)).isEqualTo("false");
    }

    @Test
    void whenTheMailServerIsDownEmailsAreRetriedWithBackoffThenGivenUp() throws Exception {
        task(rep, "Call", Instant.now().minus(1, ChronoUnit.HOURS), deal(rep, "Order", account(rep, "Acme")));
        overdue.run();
        mailer.failWith(new MailSendException("Connection refused"));

        assertThat(outbox.deliver()).isZero();
        assertThat(jdbc.queryForObject("SELECT attempts FROM email_outbox", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_error FROM email_outbox", String.class)).contains("Connection refused");
        assertThat(jdbc.queryForObject("SELECT next_attempt_at > now() FROM email_outbox", Boolean.class)).isTrue();
        // Not due again yet: nothing is retried immediately
        assertThat(outbox.deliver()).isZero();
        assertThat(jdbc.queryForObject("SELECT attempts FROM email_outbox", Integer.class)).isEqualTo(1);

        // The server comes back before the attempts run out: the email goes out
        mailer.failWith(null);
        jdbc.update("UPDATE email_outbox SET next_attempt_at = now()");
        assertThat(outbox.deliver()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status::text FROM email_outbox", String.class)).isEqualTo("SENT");
    }

    @Test
    void anEmailThatKeepsFailingIsEventuallyMarkedFailed() throws Exception {
        task(rep, "Call", Instant.now().minus(1, ChronoUnit.HOURS), deal(rep, "Order", account(rep, "Acme")));
        overdue.run();
        mailer.failWith(new MailSendException("Mailbox unavailable"));
        for (int i = 0; i < 10; i++) {
            jdbc.update("UPDATE email_outbox SET next_attempt_at = now() WHERE status = 'PENDING'");
            outbox.deliver();
        }
        assertThat(jdbc.queryForObject("SELECT status::text FROM email_outbox", String.class)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempts FROM email_outbox", Integer.class)).isEqualTo(8);
    }

    @Test
    void aLineBreakInATitleCannotInjectEmailHeaders() throws Exception {
        task(rep, "Call\\r\\nBcc: everyone@evil.test", Instant.now().minus(1, ChronoUnit.HOURS),
                deal(rep, "Order", account(rep, "Acme")));
        overdue.run();
        outbox.deliver();
        assertThat(mailer.sent().get(0).subject()).isEqualTo("Overdue follow-up: Call Bcc: everyone@evil.test");
    }

    private long task(Session s, String title, Instant due, long dealId) throws Exception {
        return id(post(s, "/api/v1/tasks", "{\"title\":\"%s\",\"dueAt\":\"%s\",\"dealId\":%d}".formatted(title, due, dealId))
                .andExpect(status().isCreated()));
    }
}
