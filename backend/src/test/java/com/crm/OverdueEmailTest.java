package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.live.email.EmailOutbox;
import com.crm.live.email.OverdueFollowUps;
import com.crm.live.email.WorkingHours;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.MailSendException;

class OverdueEmailTest extends SalesTestBase {

    @Autowired OverdueFollowUps overdue;
    @Autowired EmailOutbox outbox;

    /** Most tests are about what is sent, not when: let the company work around the clock. */
    @BeforeEach
    void alwaysWorkingHours() {
        jdbc.update("UPDATE tenants SET workday_start_minute = 0, workday_end_minute = 1440, work_days = 127");
    }

    // --- The overdue alert ------------------------------------------------------------------------

    @Test
    void anOverdueFollowUpEmailsItsAssigneeExactlyOnce() throws Exception {
        long acme = account(rep, "Acme");
        long deal = deal(rep, "Order", acme);
        long task = task(rep, "Call back Ravi", Instant.now().minus(1, ChronoUnit.HOURS), deal);
        task(rep, "Not due yet", Instant.now().plus(3, ChronoUnit.HOURS), deal);

        assertThat(overdue.run()).isEqualTo(1);
        assertThat(outbox.deliver()).isEqualTo(1);
        assertThat(overdue.run()).isZero();
        assertThat(outbox.deliver()).isZero();

        assertThat(mailer.sent()).hasSize(1);
        RecordingMailer.Sent email = mailer.sent().get(0);
        assertThat(email.to()).isEqualTo("priya@demo.test");
        assertThat(email.subject()).isEqualTo("Overdue follow-up: Call back Ravi");
        assertThat(email.body()).startsWith("Hi Priya,")
                .contains("now overdue", "About: Order (Acme)", "(Asia/Kolkata)", "http://localhost:5173/tasks/" + task);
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
                .formatted(version("tasks", task), Instant.now().minus(10, ChronoUnit.MINUTES), deal))
                .andExpect(status().isOk());

        assertThat(overdue.run()).isEqualTo(1);
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::subject)
                .containsExactly("Overdue follow-up: Send quote", "Overdue follow-up: Send quote");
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
        // Still marked, so they are not reconsidered every minute forever, and nothing is planned for them
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks WHERE overdue_notified_at IS NULL", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks WHERE next_email_at IS NOT NULL", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT payload->>'emailed' FROM events WHERE type = 'TASK_OVERDUE' AND entity_id = ?",
                String.class, rahulsTask)).isEqualTo("false");
    }

    // --- Reminders and escalation -----------------------------------------------------------------

    @Test
    void anUndoneFollowUpGetsOneReminderThenTheManagerIsToldTwoHoursAfterTheAlert() throws Exception {
        long task = task(rep, "Call back Ravi", Instant.now().minus(10, ChronoUnit.MINUTES), deal(rep, "Order", account(rep, "Acme")));
        overdue.run();
        // The reminder is planned an hour after the alert, not sent straight away
        assertThat(jdbc.queryForObject("SELECT next_email_at > now() + interval '59 minutes' FROM tasks WHERE id = ?",
                Boolean.class, task)).isTrue();
        assertThat(jdbc.queryForObject("SELECT alerted_at IS NOT NULL FROM tasks WHERE id = ?", Boolean.class, task)).isTrue();

        intervalPasses();
        overdue.run();
        // After the reminder, the manager is due two hours after the alert
        assertThat(jdbc.queryForObject("""
                SELECT next_email_at BETWEEN alerted_at + interval '119 minutes' AND alerted_at + interval '121 minutes'
                FROM tasks WHERE id = ?""", Boolean.class, task)).isTrue();

        for (int i = 0; i < 4; i++) {
            intervalPasses();
            overdue.run();
        }
        outbox.deliver();

        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::to, RecordingMailer.Sent::subject).containsExactly(
                org.assertj.core.groups.Tuple.tuple("priya@demo.test", "Overdue follow-up: Call back Ravi"),
                org.assertj.core.groups.Tuple.tuple("priya@demo.test", "Reminder: follow-up still pending: Call back Ravi"),
                org.assertj.core.groups.Tuple.tuple("meera@demo.test", "Overdue in your team: Call back Ravi (Priya Rep)"));
        assertThat(mailer.sent().get(0).body()).contains("If it is still not done by about", "your manager will be told.");
        assertThat(mailer.sent().get(1).body()).contains("still not done (it is",
                "This is the last reminder; if it is still not done by about");
        assertThat(mailer.sent().get(2).body()).startsWith("Hi Meera,")
                .contains("Priya Rep's follow-up is still not done", "despite 1 reminder:");
        assertThat(jdbc.queryForObject("SELECT next_email_at FROM tasks WHERE id = ?", Instant.class, task)).isNull();
    }

    @Test
    void whenTheManagerWouldBeToldAfterHoursTheAlertSaysNextWorkingDay() throws Exception {
        // The working day ends an hour from now (and tomorrow is off), so "two hours later" is after hours
        java.time.ZonedDateTime local = Instant.now().atZone(ZoneId.of("Asia/Kolkata"));
        int minute = local.getHour() * 60 + local.getMinute();
        jdbc.update("UPDATE tenants SET workday_start_minute = 0, workday_end_minute = ?, work_days = ?",
                Math.min(minute + 60, 1440), WorkingHours.bit(local.getDayOfWeek()));
        task(rep, "Call", Instant.now().minus(10, ChronoUnit.MINUTES), deal(rep, "Order", account(rep, "Acme")));

        overdue.run();
        outbox.deliver();

        assertThat(mailer.sent()).singleElement().satisfies(e -> assertThat(e.body())
                .contains("If it is still not done by the start of the next working day, your manager will be told.")
                .doesNotContain("by about"));
    }

    @Test
    void theOverdueAlertWaitsFiveMinutesAfterTheDueTime() throws Exception {
        long task = task(rep, "Call", Instant.now().minus(1, ChronoUnit.MINUTES), deal(rep, "Order", account(rep, "Acme")));
        assertThat(overdue.run()).isEqualTo(1);
        outbox.deliver();
        assertThat(mailer.sent()).isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT next_email_at BETWEEN due_at + interval '299 seconds' AND due_at + interval '301 seconds'
                FROM tasks WHERE id = ?""", Boolean.class, task)).isTrue();

        intervalPasses();
        overdue.run();
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::subject).containsExactly("Overdue follow-up: Call");
    }

    @Test
    void someoneWithoutATeamManagerIsEscalatedToTheAdmins() throws Exception {
        long deal = deal(outsider, "Order", account(outsider, "Acme"));
        task(outsider, "Olu's call", Instant.now().minus(10, ChronoUnit.MINUTES), deal);
        for (int i = 0; i < 6; i++) {
            overdue.run();
            intervalPasses();
        }
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::to).containsExactly("olu@demo.test", "olu@demo.test",
                "admin@demo.test");
        assertThat(mailer.sent().get(0).body()).contains("the admins will be told.");
        assertThat(mailer.sent().get(2).subject()).isEqualTo("Overdue follow-up of Olu Rep: Olu's call");
        assertThat(mailer.sent().get(2).body()).contains("Olu Rep has no team manager, so the admins are told.");
    }

    @Test
    void completingOrReschedulingStopsTheEmails() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        long done = task(rep, "Done later", Instant.now().minus(10, ChronoUnit.MINUTES), deal);
        long moved = task(rep, "Moved", Instant.now().minus(10, ChronoUnit.MINUTES), deal);
        overdue.run();
        post(rep, "/api/v1/tasks/" + done + "/complete", "").andExpect(status().isOk());
        put(rep, "/api/v1/tasks/" + moved, "{\"version\":%d,\"title\":\"Moved\",\"dueAt\":\"%s\",\"dealId\":%d}"
                .formatted(version("tasks", moved), Instant.now().plus(1, ChronoUnit.DAYS), deal))
                .andExpect(status().isOk());
        intervalPasses();
        outbox.deliver();
        mailer.reset();

        overdue.run();
        outbox.deliver();
        assertThat(mailer.sent()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks WHERE next_email_at IS NOT NULL", Long.class)).isZero();
    }

    @Test
    void editingAFollowUpDoesNotCancelItsPlannedEmail() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        long task = task(rep, "Call", Instant.now().minus(10, ChronoUnit.MINUTES), deal);
        overdue.run();
        Instant planned = jdbc.queryForObject("SELECT next_email_at FROM tasks WHERE id = ?", Instant.class, task);
        put(rep, "/api/v1/tasks/" + task, "{\"version\":%d,\"title\":\"Call Ravi\",\"dueAt\":\"%s\",\"dealId\":%d}"
                .formatted(version("tasks", task), jdbc.queryForObject("SELECT due_at FROM tasks WHERE id = ?", Instant.class, task), deal))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT next_email_at FROM tasks WHERE id = ?", Instant.class, task)).isEqualTo(planned);
    }

    // --- One email per person, working hours, "due soon", preferences --------------------------------

    @Test
    void severalFollowUpsMakeOneEmail() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        task(rep, "Call Ravi", Instant.now().minus(30, ChronoUnit.MINUTES), deal);
        task(rep, "Send brochure", Instant.now().minus(20, ChronoUnit.MINUTES), deal);
        task(rep, "Book demo", Instant.now().minus(10, ChronoUnit.MINUTES), deal);

        overdue.run();
        outbox.deliver();

        assertThat(mailer.sent()).hasSize(1);
        RecordingMailer.Sent email = mailer.sent().get(0);
        assertThat(email.subject()).isEqualTo("3 follow-ups need your attention");
        assertThat(email.body()).contains("Overdue now (3)", "- Call Ravi", "- Send brochure", "- Book demo");
    }

    @Test
    void anEmailToSomeoneBringsTheirOtherRemindersAlong() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        long first = task(rep, "Call Ravi", Instant.now().minus(30, ChronoUnit.MINUTES), deal);
        task(rep, "Send brochure", Instant.now().minus(20, ChronoUnit.MINUTES), deal);
        long waiting = task(rep, "Book demo", Instant.now().minus(10, ChronoUnit.MINUTES), deal);
        long justAlerted = task(rep, "Fresh call", Instant.now().minus(10, ChronoUnit.MINUTES), deal);
        long rahulsTask = task(rep, "Rahul's call", Instant.now().minus(10, ChronoUnit.MINUTES), deal);
        jdbc.update("UPDATE tasks SET assignee_id = ? WHERE id = ?", rahul.getId(), rahulsTask);
        overdue.run();
        outbox.deliver();
        mailer.reset();
        // One reminder falls due now; the others are 20 minutes away, one had its alert only 10 minutes
        // ago (reminder 50 minutes away), and one already had its reminder
        jdbc.update("UPDATE tasks SET next_email_at = now() + interval '20 minutes'");
        jdbc.update("UPDATE tasks SET next_email_at = now() WHERE id = ?", first);
        jdbc.update("UPDATE tasks SET next_email_at = now() + interval '50 minutes' WHERE id = ?", justAlerted);
        jdbc.update("UPDATE tasks SET emails_sent = 2 WHERE id = ?", waiting);

        overdue.run();
        outbox.deliver();

        assertThat(mailer.sent()).singleElement().satisfies(e -> {
            assertThat(e.to()).isEqualTo("priya@demo.test");
            assertThat(e.subject()).isEqualTo("3 follow-ups need your attention");
            assertThat(e.body()).contains("Still not done (2)", "- Call Ravi", "- Send brochure",
                    "Still overdue (1)", "- Book demo").doesNotContain("Rahul's call").doesNotContain("Fresh call");
        });
        // Its reminder keeps its own time: not minutes after its alert
        assertThat(jdbc.queryForObject("SELECT emails_sent FROM tasks WHERE id = ?", Integer.class, justAlerted)).isEqualTo(1);
        // The reminder that came early is done; the one waiting for the manager was only listed
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks WHERE emails_sent = 2", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT next_email_at > now() + interval '19 minutes' FROM tasks WHERE id = ?",
                Boolean.class, waiting)).isTrue();
        // Rahul's reminder keeps its own time
        assertThat(jdbc.queryForObject("SELECT emails_sent FROM tasks WHERE id = ?", Integer.class, rahulsTask)).isEqualTo(1);
    }

    @Test
    void outsideWorkingHoursEmailsWaitForTheNextWorkingTime() throws Exception {
        task(rep, "Call", Instant.now().minus(10, ChronoUnit.MINUTES), deal(rep, "Order", account(rep, "Acme")));
        // The company works only tomorrow
        int tomorrow = WorkingHours.bit(Instant.now().atZone(ZoneId.of("Asia/Kolkata")).getDayOfWeek().plus(1));
        jdbc.update("UPDATE tenants SET work_days = ?", tomorrow);

        assertThat(overdue.run()).isEqualTo(1);
        outbox.deliver();
        assertThat(mailer.sent()).isEmpty();
        // The live feed did not wait
        assertThat(countEvents("TASK_OVERDUE")).isEqualTo(1);

        alwaysWorkingHours();
        overdue.run();
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::subject).containsExactly("Overdue follow-up: Call");
    }

    @Test
    void aDueSoonNoticeComesBeforeTheDeadline() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        long task = task(rep, "Call Ravi", Instant.now().plus(20, ChronoUnit.MINUTES), deal);
        jdbc.update("UPDATE tasks SET created_at = now() - interval '1 day' WHERE id = ?", task);
        // Made 10 minutes before its due time: its creator knows, no notice
        task(rep, "Just made", Instant.now().plus(10, ChronoUnit.MINUTES), deal);

        overdue.run();
        overdue.run();
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::subject).containsExactly("Due soon: Call Ravi");
        assertThat(mailer.sent().get(0).body()).contains("This follow-up is due in 1", "Call Ravi");

        // Its deadline passes: now the overdue alert, once
        jdbc.update("UPDATE tasks SET due_at = now() - interval '10 minutes' WHERE id = ?", task);
        overdue.run();
        overdue.run();
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::subject).containsExactly("Due soon: Call Ravi",
                "Overdue follow-up: Call Ravi");
    }

    @Test
    void peopleCanTurnOffRemindersButTheAlertAndTheManagerStillGo() throws Exception {
        put(rep, "/api/v1/me/email-preferences", "{\"dueSoon\":false,\"reminders\":false}").andExpect(status().isOk());
        get(rep, "/api/v1/me/email-preferences").andExpect(jsonPath("$.reminders").value(false));
        task(rep, "Call", Instant.now().minus(10, ChronoUnit.MINUTES), deal(rep, "Order", account(rep, "Acme")));

        for (int i = 0; i < 6; i++) {
            overdue.run();
            intervalPasses();
        }
        outbox.deliver();

        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::subject)
                .containsExactlyInAnyOrder("Overdue follow-up: Call", "Overdue in your team: Call (Priya Rep)");
    }

    @Test
    void adminsSetTheWorkingHours() throws Exception {
        put(admin, "/api/v1/settings/notifications", "{\"workdayStart\":\"10:00\",\"workdayEnd\":\"18:30\",\"workDays\":[1,2,3,4,5]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workdayStart").value("10:00"))
                .andExpect(jsonPath("$.workDays.length()").value(5));
        assertThat(jdbc.queryForObject("SELECT work_days FROM tenants WHERE slug = 'demo'", Integer.class)).isEqualTo(31);
        get(rep, "/api/v1/settings/notifications").andExpect(jsonPath("$.workdayEnd").value("18:30"))
                .andExpect(jsonPath("$.maxReminders").value(1)).andExpect(jsonPath("$.escalateAfterMinutes").value(120))
                .andExpect(jsonPath("$.overdueGraceMinutes").value(5));

        put(admin, "/api/v1/settings/notifications", "{\"workdayStart\":\"18:00\",\"workdayEnd\":\"09:00\",\"workDays\":[1]}")
                .andExpect(status().isBadRequest());
        put(admin, "/api/v1/settings/notifications", "{\"workdayStart\":\"09:00\",\"workdayEnd\":\"18:00\",\"workDays\":[8]}")
                .andExpect(status().isBadRequest());
        put(rep, "/api/v1/settings/notifications", "{\"workdayStart\":\"00:00\",\"workdayEnd\":\"24:00\",\"workDays\":[1]}")
                .andExpect(status().isForbidden());
    }

    // --- Delivery problems ------------------------------------------------------------------------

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
    void aPermanentRefusalIsNotRetried() throws Exception {
        task(rep, "Call", Instant.now().minus(1, ChronoUnit.HOURS), deal(rep, "Order", account(rep, "Acme")));
        overdue.run();
        mailer.failWith(new com.crm.live.email.Mailer.PermanentFailure("550 5.1.1 User unknown", null));

        assertThat(outbox.deliver()).isZero();
        assertThat(jdbc.queryForObject("SELECT status::text FROM email_outbox", String.class)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempts FROM email_outbox", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_error FROM email_outbox", String.class)).contains("User unknown");
    }

    @Test
    void adminsSeeDeliveryProblemsAndCanRetry() throws Exception {
        get(admin, "/api/v1/admin/email/status").andExpect(status().isOk()).andExpect(jsonPath("$.healthy").value(true));
        get(rep, "/api/v1/admin/email/status").andExpect(status().isForbidden());

        task(rep, "Call", Instant.now().minus(1, ChronoUnit.HOURS), deal(rep, "Order", account(rep, "Acme")));
        overdue.run();
        mailer.failWith(new MailSendException("535 Authentication failed"));
        for (int i = 0; i < 10; i++) {
            jdbc.update("UPDATE email_outbox SET next_attempt_at = now() WHERE status = 'PENDING'");
            outbox.deliver();
        }
        get(admin, "/api/v1/admin/email/status")
                .andExpect(jsonPath("$.healthy").value(false))
                .andExpect(jsonPath("$.failedRecently").value(1))
                .andExpect(jsonPath("$.lastError").value(org.hamcrest.Matchers.containsString("535 Authentication failed")));
        get(admin, "/api/v1/admin/email/recent?status=FAILED").andExpect(jsonPath("$[0].to").value("priya@demo.test"));

        // The password is fixed: one click sends everything that failed
        mailer.failWith(null);
        post(admin, "/api/v1/admin/email/retry-failed", "").andExpect(status().isOk());
        assertThat(outbox.deliver()).isEqualTo(1);
        get(admin, "/api/v1/admin/email/status").andExpect(jsonPath("$.healthy").value(true));
    }

    @Test
    void anAdminCanSendThemselvesATestEmail() throws Exception {
        post(admin, "/api/v1/admin/email/test", "").andExpect(status().isAccepted());
        post(rep, "/api/v1/admin/email/test", "").andExpect(status().isForbidden());
        outbox.deliver();
        assertThat(mailer.sent()).singleElement().satisfies(e -> {
            assertThat(e.to()).isEqualTo("admin@demo.test");
            assertThat(e.subject()).isEqualTo("Pipewise test email");
        });
    }

    @Test
    void aLineBreakInATitleCannotInjectEmailHeaders() throws Exception {
        task(rep, "Call\\r\\nBcc: everyone@evil.test", Instant.now().minus(1, ChronoUnit.HOURS),
                deal(rep, "Order", account(rep, "Acme")));
        overdue.run();
        outbox.deliver();
        assertThat(mailer.sent().get(0).subject()).isEqualTo("Overdue follow-up: Call Bcc: everyone@evil.test");
    }

    /** Instead of waiting an hour: bring every planned email forward to now. */
    private void intervalPasses() {
        jdbc.update("UPDATE tasks SET next_email_at = now() WHERE next_email_at IS NOT NULL");
    }

    private long task(Session s, String title, Instant due, long dealId) throws Exception {
        return id(post(s, "/api/v1/tasks", "{\"title\":\"%s\",\"dueAt\":\"%s\",\"dealId\":%d}".formatted(title, due, dealId))
                .andExpect(status().isCreated()));
    }
}
