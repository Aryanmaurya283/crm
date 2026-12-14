package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.live.email.EmailOutbox;
import com.crm.workflow.WorkflowEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WorkflowTest extends SalesTestBase {

    @Autowired WorkflowEngine engine;
    @Autowired EmailOutbox outbox;

    @BeforeEach
    void alwaysWorkingHours() {
        jdbc.update("UPDATE tenants SET workday_start_minute = 0, workday_end_minute = 1440, work_days = 127, new_lead_alerts = false");
    }

    @Test
    void aBigDealReachingProspectGetsATaskAndTheManagerIsEmailed() throws Exception {
        long rule = workflow("""
                {"name":"Big deal","trigger":"DEAL_STAGE_CHANGED",
                 "conditions":[{"field":"STAGE","op":"IS_ANY_OF","ids":[%d]},{"field":"AMOUNT","op":"AT_LEAST","amountMinor":4000000}],
                 "actions":[{"type":"CREATE_TASK","title":"Send proposal for {{deal}}","dueInHours":4,"assignee":"OWNER"},
                            {"type":"SEND_EMAIL","recipients":["MANAGER"],"subject":"Big deal: {{deal}} ({{amount}})",
                             "body":"{{owner}} moved {{deal}} from {{previousStage}} to {{stage}}. {{link}}"}]}
                """.formatted(stage("Prospect")));
        long acme = account(rep, "Acme");
        long big = deal(rep, "Order", acme);
        long small = id(post(rep, "/api/v1/deals", "{\"title\":\"Tiny\",\"amountMinor\":100000,\"accountId\":%d}".formatted(acme)));
        move(big, "Prospect");
        move(small, "Prospect");

        assertThat(engine.runDue()).isEqualTo(1);
        outbox.deliver();

        assertThat(jdbc.queryForObject("SELECT title FROM tasks WHERE deal_id = ?", String.class, big)).isEqualTo("Send proposal for Order");
        assertThat(jdbc.queryForObject("SELECT assignee_id FROM tasks WHERE deal_id = ?", Long.class, big)).isEqualTo(priya.getId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks WHERE deal_id = ?", Integer.class, small)).isZero();
        assertThat(mailer.sent()).singleElement().satisfies(m -> {
            assertThat(m.to()).isEqualTo("meera@demo.test");
            assertThat(m.subject()).isEqualTo("Big deal: Order (₹50,000.00)");
            assertThat(m.body()).contains("Priya Rep moved Order from Lead to Prospect", "/deals/" + big, "workflow \"Big deal\"");
        });
        get(admin, "/api/v1/admin/workflows/" + rule + "/runs").andExpect(jsonPath("$[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$[0].result[0]").value(org.hamcrest.Matchers.startsWith("Created: Task \"Send proposal for Order\" for Priya Rep")));
        get(admin, "/api/v1/admin/workflows").andExpect(jsonPath("$[0].summary[0]").value("When a deal moves to another stage"))
                .andExpect(jsonPath("$[0].summary[1]").value("If stage is Prospect and amount is at least ₹40,000.00"));
        // The live feed says a rule did it, not a person
        get(manager, "/api/v1/feed").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.type=='TASK_CREATED')].summary")
                        .value(org.hamcrest.Matchers.hasItem("The workflow \"Big deal\" planned the follow-up \"Send proposal for Order\"")));
    }

    @Test
    void newLeadsAreSharedOutInTurn() throws Exception {
        workflow("""
                {"name":"Share leads","trigger":"DEAL_CREATED",
                 "actions":[{"type":"ASSIGN_OWNER","assignMode":"ROUND_ROBIN","userIds":[%d,%d]},
                            {"type":"CREATE_TASK","title":"Call {{contact}}{{account}} today","dueInHours":2}]}
                """.formatted(priya.getId(), rahul.getId()));
        long acme = account(manager, "Acme");
        long a = deal(manager, "A", acme);
        long b = deal(manager, "B", acme);
        long c = deal(manager, "C", acme);

        engine.runDue();

        assertThat(owner(a)).isEqualTo(priya.getId());
        assertThat(owner(b)).isEqualTo(rahul.getId());
        assertThat(owner(c)).isEqualTo(priya.getId());
        // The task goes to the new owner, not to whoever created the deal
        assertThat(jdbc.queryForObject("SELECT assignee_id FROM tasks WHERE deal_id = ?", Long.class, b)).isEqualTo(rahul.getId());
        assertThat(countEvents("DEAL_REASSIGNED")).isEqualTo(3);
    }

    @Test
    void quietDealsGetANudgeOncePerQuietSpell() throws Exception {
        workflow("""
                {"name":"Stale","trigger":"DEAL_IDLE","idleDays":3,
                 "actions":[{"type":"ADD_NOTE","body":"No activity for {{idleDays}} days."},
                            {"type":"SEND_EMAIL","recipients":["OWNER"],"subject":"{{deal}} has gone quiet","body":"{{link}}"}]}
                """);
        long deal = deal(rep, "Order", account(rep, "Acme"));
        deal(rep, "Fresh", account(rep, "Beta"));
        jdbc.update("UPDATE deals SET stage_changed_at = now() - INTERVAL '4 days', created_at = now() - INTERVAL '4 days' WHERE id = ?", deal);

        assertThat(engine.scanIdle()).isEqualTo(1);
        engine.runDue();
        // The rule's own note is not activity: the deal is still in the same quiet spell, so no repeat
        assertThat(engine.scanIdle()).isZero();
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::subject).containsExactly("Order has gone quiet");
        assertThat(jdbc.queryForObject("SELECT body FROM activities WHERE deal_id = ?", String.class, deal))
                .isEqualTo("[Workflow: Stale] No activity for 4 days.");

        // Someone works the deal, then it goes quiet again: a new nudge
        post(rep, "/api/v1/activities", "{\"type\":\"CALL\",\"body\":\"Called\",\"dealId\":%d}".formatted(deal)).andExpect(status().isCreated());
        jdbc.update("UPDATE activities SET created_at = now() - INTERVAL '84 hours' WHERE workflow_id IS NULL");
        assertThat(engine.scanIdle()).isEqualTo(1);
    }

    @Test
    void aNoteFromARuleDoesNotMeetAResponseSla() throws Exception {
        post(admin, "/api/v1/admin/sla/policies", "{\"stageId\":%d,\"kind\":\"RESPONSE\",\"targetMinutes\":60}".formatted(stage("Lead")))
                .andExpect(status().isCreated());
        workflow("""
                {"name":"Welcome note","trigger":"DEAL_CREATED","actions":[{"type":"ADD_NOTE","body":"Lead received."}]}
                """);
        long deal = deal(rep, "Order", account(rep, "Acme"));
        engine.runDue();
        get(rep, "/api/v1/deals/" + deal + "/sla").andExpect(jsonPath("$[0].status").value("ON_TRACK"));
    }

    @Test
    void previewShowsWhatWouldHappenAndChangesNothing() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        post(admin, "/api/v1/admin/workflows/preview", """
                {"dealId":%d,"workflow":{"name":"Try","trigger":"DEAL_WON",
                 "conditions":[{"field":"AMOUNT","op":"AT_LEAST","amountMinor":10000000}],
                 "actions":[{"type":"CREATE_TASK","title":"Kick-off with {{account}}","dueInHours":8,"assignee":"MANAGER"},
                            {"type":"SEND_EMAIL","recipients":["ADMINS"],"subject":"Won: {{deal}}","body":"Well done {{owner}}"}]}}
                """.formatted(deal)).andExpect(status().isOk())
                .andExpect(jsonPath("$.matches").value(false))
                .andExpect(jsonPath("$.conditions[0].text").value("amount is at least ₹1,00,000.00"))
                .andExpect(jsonPath("$.conditions[0].passed").value(false))
                .andExpect(jsonPath("$.actions[0]").value(org.hamcrest.Matchers.startsWith("Would create: Task \"Kick-off with Acme\" for Meera Manager")))
                .andExpect(jsonPath("$.actions[1]").value("Would email Demo Admin: \"Won: Order\""));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox", Integer.class)).isZero();
    }

    @Test
    void mistakesAreCaughtWhenSaving() throws Exception {
        String[] bad = {
                // a typo in a placeholder
                "{\"name\":\"x\",\"trigger\":\"DEAL_WON\",\"actions\":[{\"type\":\"ADD_NOTE\",\"body\":\"Hi {{dael}}\"}]}",
                // "previous stage" only exists when a deal moves
                "{\"name\":\"x\",\"trigger\":\"DEAL_CREATED\",\"conditions\":[{\"field\":\"FROM_STAGE\",\"op\":\"IS_ANY_OF\",\"ids\":[1]}],\"actions\":[{\"type\":\"ADD_NOTE\",\"body\":\"x\"}]}",
                // idle rules need a number of days
                "{\"name\":\"x\",\"trigger\":\"DEAL_IDLE\",\"actions\":[{\"type\":\"ADD_NOTE\",\"body\":\"x\"}]}",
                // nothing to do
                "{\"name\":\"x\",\"trigger\":\"DEAL_WON\",\"actions\":[]}",
                // a person from another company
                "{\"name\":\"x\",\"trigger\":\"DEAL_WON\",\"actions\":[{\"type\":\"ASSIGN_OWNER\",\"userIds\":[%d]}]}".formatted(otherAdminId),
        };
        for (String json : bad) {
            post(admin, "/api/v1/admin/workflows", json).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_WORKFLOW"));
        }
        post(manager, "/api/v1/admin/workflows", "{\"name\":\"x\",\"trigger\":\"DEAL_WON\",\"actions\":[{\"type\":\"ADD_NOTE\",\"body\":\"x\"}]}")
                .andExpect(status().isForbidden());
        long rule = workflow("{\"name\":\"Mine\",\"trigger\":\"DEAL_WON\",\"actions\":[{\"type\":\"ADD_NOTE\",\"body\":\"Won\"}]}");
        Session otherAdmin = loginTo("other", "admin@other.test");
        get(otherAdmin, "/api/v1/admin/workflows").andExpect(jsonPath("$").isEmpty());
        delete(otherAdmin, "/api/v1/admin/workflows/" + rule).andExpect(status().isNotFound());
    }

    @Test
    void aRuleThatKeepsFailingIsPausedAndAdminsAreTold() throws Exception {
        long rule = workflow("{\"name\":\"Broken\",\"trigger\":\"DEAL_CREATED\",\"actions\":[{\"type\":\"ADD_NOTE\",\"body\":\"x\"}]}");
        deal(rep, "Order", account(rep, "Acme"));
        // Simulate a rule the code can no longer carry out
        jdbc.update("UPDATE workflows SET actions = '[{\"type\":\"NO_SUCH_ACTION\"}]', consecutive_failures = 4");

        for (int attempt = 0; attempt < 3; attempt++) {
            engine.runDue();
            jdbc.update("UPDATE workflow_runs SET next_attempt_at = now()");
        }

        assertThat(jdbc.queryForObject("SELECT status::text FROM workflow_runs", String.class)).isEqualTo("FAILED");
        get(admin, "/api/v1/admin/workflows").andExpect(jsonPath("$[0].active").value(false))
                .andExpect(jsonPath("$[0].pausedReason").value(org.hamcrest.Matchers.startsWith("Paused automatically after 5 runs")));
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::subject).containsExactly("Workflow paused: Broken");

        // Fixed and switched back on: the failed run can be retried
        put(admin, "/api/v1/admin/workflows/" + rule,
                "{\"name\":\"Broken\",\"trigger\":\"DEAL_CREATED\",\"active\":true,\"actions\":[{\"type\":\"ADD_NOTE\",\"body\":\"x\"}]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.pausedReason").doesNotExist());
        long run = jdbc.queryForObject("SELECT id FROM workflow_runs", Long.class);
        post(admin, "/api/v1/admin/workflows/runs/" + run + "/retry", "").andExpect(status().isOk());
        assertThat(engine.runDue()).isEqualTo(1);
    }

    @Test
    void aBurstIsCappedPerHour() throws Exception {
        workflow("{\"name\":\"Noisy\",\"trigger\":\"DEAL_CREATED\",\"actions\":[{\"type\":\"ADD_NOTE\",\"body\":\"x\"}]}");
        long acme = account(rep, "Acme");
        for (int i = 0; i < 7; i++) {
            deal(rep, "D" + i, acme);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_runs", Integer.class)).isEqualTo(5);
        get(admin, "/api/v1/admin/workflows").andExpect(jsonPath("$[0].throttled").value(2));
    }

    private long workflow(String json) throws Exception {
        return id(post(admin, "/api/v1/admin/workflows", json).andExpect(status().isCreated()));
    }

    private void move(long deal, String stageName) throws Exception {
        post(rep, "/api/v1/deals/" + deal + "/stage", "{\"version\":%d,\"stageId\":%d}".formatted(version("deals", deal), stage(stageName)))
                .andExpect(status().isOk());
    }

    private long owner(long deal) {
        return jdbc.queryForObject("SELECT owner_id FROM deals WHERE id = ?", Long.class, deal);
    }
}
