package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.live.email.EmailOutbox;
import com.crm.live.email.NewLeadAlerts;
import com.crm.sla.SlaMonitor;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class LeadAlertAndSlaTest extends SalesTestBase {

    @Autowired NewLeadAlerts leadAlerts;
    @Autowired SlaMonitor slaMonitor;
    @Autowired EmailOutbox outbox;

    @BeforeEach
    void alwaysWorkingHours() {
        jdbc.update("UPDATE tenants SET workday_start_minute = 0, workday_end_minute = 1440, work_days = 127");
    }

    // --- New-lead alerts --------------------------------------------------------------------------

    @Test
    void aNewLeadIsAnnouncedToAdminsAndTheTeamManagerButNotItsCreator() throws Exception {
        long acme = account(rep, "Acme");
        long deal = deal(rep, "Order", acme);

        assertThat(leadAlerts.run()).isEqualTo(1);
        outbox.deliver();

        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::to)
                .containsExactlyInAnyOrder("admin@demo.test", "meera@demo.test");
        RecordingMailer.Sent email = mailer.sent().get(0);
        assertThat(email.subject()).isEqualTo("New lead: Order (Acme)");
        assertThat(email.body()).contains("A new lead was added:", "For: Acme", "Value: ₹50,000.00", "Stage: Lead",
                "Owner: Priya Rep", "http://localhost:5173/deals/" + deal);

        assertThat(leadAlerts.run()).isZero();
        outbox.deliver();
        assertThat(mailer.sent()).hasSize(2);
    }

    @Test
    void aBurstOfLeadsIsOneEmailPerPerson() throws Exception {
        long acme = account(rep, "Acme");
        deal(rep, "A", acme);
        deal(rep, "B", acme);
        deal(manager, "C", acme);

        leadAlerts.run();
        outbox.deliver();

        // Meera added C herself, so she hears about A and B only
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::to, RecordingMailer.Sent::subject)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("admin@demo.test", "3 new leads"),
                        org.assertj.core.groups.Tuple.tuple("meera@demo.test", "2 new leads"));
    }

    @Test
    void peopleAndCompaniesCanSwitchLeadAlertsOff() throws Exception {
        put(admin, "/api/v1/me/email-preferences", "{\"newLeads\":false}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.newLeads").value(false))
                .andExpect(jsonPath("$.reminders").value(true));
        deal(rep, "Order", account(rep, "Acme"));
        leadAlerts.run();
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::to).containsExactly("meera@demo.test");

        put(admin, "/api/v1/settings/notifications",
                "{\"workdayStart\":\"00:00\",\"workdayEnd\":\"24:00\",\"workDays\":[1,2,3,4,5,6,7],\"newLeadAlerts\":false}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.newLeadAlerts").value(false));
        deal(rep, "Second", account(rep, "Beta"));
        leadAlerts.run();
        // Switched off: the pending lead is dropped, so switching back on does not announce it late
        put(admin, "/api/v1/settings/notifications",
                "{\"workdayStart\":\"00:00\",\"workdayEnd\":\"24:00\",\"workDays\":[1,2,3,4,5,6,7],\"newLeadAlerts\":true}")
                .andExpect(status().isOk());
        assertThat(leadAlerts.run()).isZero();
        outbox.deliver();
        assertThat(mailer.sent()).hasSize(1);
    }

    @Test
    void leadsAddedOutsideWorkingHoursWaitForTheMorning() throws Exception {
        closedNow();
        deal(rep, "Night lead", account(rep, "Acme"));
        assertThat(leadAlerts.run()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deals WHERE lead_alert_pending", Integer.class)).isEqualTo(1);

        alwaysWorkingHours();
        assertThat(leadAlerts.run()).isEqualTo(1);
    }

    // --- SLA ------------------------------------------------------------------------------------

    @Test
    void loggingACallMeetsAResponseSla() throws Exception {
        responsePolicy(stage("Lead"), 120);
        long deal = deal(rep, "Order", account(rep, "Acme"));

        get(rep, "/api/v1/deals/" + deal + "/sla").andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("ON_TRACK"))
                .andExpect(jsonPath("$[0].label").value("first response within 2 working hours in Lead"));

        post(rep, "/api/v1/activities", "{\"type\":\"CALL\",\"body\":\"Intro call\",\"dealId\":%d}".formatted(deal))
                .andExpect(status().isCreated());

        get(rep, "/api/v1/deals/" + deal + "/sla").andExpect(jsonPath("$[0].status").value("MET"));
        get(manager, "/api/v1/sla/report").andExpect(status().isOk())
                .andExpect(jsonPath("$.met").value(1)).andExpect(jsonPath("$.metPercent").value(100))
                .andExpect(jsonPath("$.people[0].name").value("Priya Rep"));
        // Olu sees only his own deals: none
        get(outsider, "/api/v1/sla/report").andExpect(jsonPath("$.people").isEmpty());
    }

    @Test
    void aBreachIsRecordedOnceAndTellsTheOwnerAndTheirManager() throws Exception {
        responsePolicy(stage("Lead"), 60);
        long deal = deal(rep, "Order", account(rep, "Acme"));
        jdbc.update("UPDATE sla_timers SET warn_at = now() - INTERVAL '20 minutes', due_at = now() - INTERVAL '1 minute'");

        assertThat(slaMonitor.run()).isEqualTo(1);
        assertThat(slaMonitor.run()).isZero();
        outbox.deliver();

        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::to, RecordingMailer.Sent::subject)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("priya@demo.test", "SLA missed: Order"),
                        org.assertj.core.groups.Tuple.tuple("meera@demo.test", "SLA missed in your team: Order (Priya Rep)"));
        assertThat(countEvents("SLA_BREACHED")).isEqualTo(1);
        get(manager, "/api/v1/feed").andExpect(status().isOk());
        get(rep, "/api/v1/sla/open").andExpect(jsonPath("$[0].status").value("BREACHED"));

        // Moving on late ends it as missed
        post(rep, "/api/v1/deals/" + deal + "/stage", "{\"version\":%d,\"stageId\":%d}".formatted(version("deals", deal), stage("Prospect")))
                .andExpect(status().isOk());
        get(rep, "/api/v1/deals/" + deal + "/sla").andExpect(jsonPath("$[0].status").value("MISSED"));
        get(admin, "/api/v1/sla/report").andExpect(jsonPath("$.missed").value(1)).andExpect(jsonPath("$.metPercent").value(0));
    }

    @Test
    void theOwnerIsWarnedBeforeTheDeadline() throws Exception {
        responsePolicy(stage("Lead"), 60);
        deal(rep, "Order", account(rep, "Acme"));
        jdbc.update("UPDATE sla_timers SET warn_at = now() - INTERVAL '1 minute', due_at = now() + INTERVAL '10 minutes'");

        assertThat(slaMonitor.run()).isZero();
        slaMonitor.run();
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::to, RecordingMailer.Sent::subject)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("priya@demo.test", "SLA at risk: Order"));
        get(rep, "/api/v1/sla/open").andExpect(jsonPath("$[0].status").value("AT_RISK"));
    }

    @Test
    void timersFollowTheDealThroughThePipeline() throws Exception {
        long deal = deal(rep, "Existing", account(rep, "Acme"));
        // A new rule applies at once to deals already in the stage
        int leadRule = responsePolicy(stage("Lead"), 60);
        id(post(admin, "/api/v1/admin/sla/policies", "{\"stageId\":%d,\"kind\":\"STAGE_TIME\",\"targetMinutes\":600}"
                .formatted(stage("Prospect"))).andExpect(status().isCreated()));
        get(rep, "/api/v1/deals/" + deal + "/sla").andExpect(jsonPath("$.length()").value(1));

        post(rep, "/api/v1/deals/" + deal + "/stage", "{\"version\":%d,\"stageId\":%d}".formatted(version("deals", deal), stage("Prospect")))
                .andExpect(status().isOk());
        get(rep, "/api/v1/deals/" + deal + "/sla").andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].label").value("leave Prospect within 10 working hours"))
                .andExpect(jsonPath("$[0].status").value("ON_TRACK"))
                .andExpect(jsonPath("$[1].status").value("MET"));

        // Reassigning hands the running clock to the new owner; deleting cancels it
        put(manager, "/api/v1/deals/" + deal, "{\"version\":%d,\"title\":\"Existing\",\"amountMinor\":5000000,\"accountId\":%d,\"ownerId\":%d}"
                .formatted(version("deals", deal), jdbc.queryForObject("SELECT account_id FROM deals WHERE id = ?", Long.class, deal),
                        rahul.getId())).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT owner_id FROM sla_timers WHERE ended_at IS NULL", Long.class)).isEqualTo(rahul.getId());
        delete(manager, "/api/v1/deals/" + deal).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT outcome::text FROM sla_timers WHERE policy_id <> ?", String.class, leadRule))
                .isEqualTo("CANCELLED");
    }

    @Test
    void switchingARuleOffCancelsItsClocks() throws Exception {
        int rule = responsePolicy(stage("Lead"), 60);
        deal(rep, "Order", account(rep, "Acme"));
        put(admin, "/api/v1/admin/sla/policies/" + rule, "{\"targetMinutes\":90,\"active\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false)).andExpect(jsonPath("$.running").value(0));
        assertThat(jdbc.queryForObject("SELECT outcome::text FROM sla_timers", String.class)).isEqualTo("CANCELLED");
    }

    @Test
    void onlyAdminsWriteRulesAndOnlyForOpenStages() throws Exception {
        post(manager, "/api/v1/admin/sla/policies", "{\"stageId\":%d,\"kind\":\"RESPONSE\",\"targetMinutes\":60}"
                .formatted(stage("Lead"))).andExpect(status().isForbidden());
        post(admin, "/api/v1/admin/sla/policies", "{\"stageId\":%d,\"kind\":\"RESPONSE\",\"targetMinutes\":60}"
                .formatted(stage("Client"))).andExpect(status().isBadRequest());
        responsePolicy(stage("Lead"), 60);
        post(admin, "/api/v1/admin/sla/policies", "{\"stageId\":%d,\"kind\":\"RESPONSE\",\"targetMinutes\":30}"
                .formatted(stage("Lead"))).andExpect(status().isConflict());
        get(rep, "/api/v1/sla/policies").andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
    }

    private int responsePolicy(int stageId, int minutes) throws Exception {
        return (int) id(post(admin, "/api/v1/admin/sla/policies", "{\"stageId\":%d,\"kind\":\"RESPONSE\",\"targetMinutes\":%d}"
                .formatted(stageId, minutes)).andExpect(status().isCreated()));
    }

    /** Working hours that do not include this minute. */
    private void closedNow() {
        ZonedDateTime now = ZonedDateTime.now(ZoneId.of("Asia/Kolkata"));
        int minute = now.getHour() * 60 + now.getMinute();
        int start = (minute + 120) % 1380;
        jdbc.update("UPDATE tenants SET workday_start_minute = ?, workday_end_minute = ?, work_days = 127", start, start + 30);
    }
}
