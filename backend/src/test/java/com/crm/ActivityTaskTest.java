package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;

class ActivityTaskTest extends SalesTestBase {

    @Test
    void anActivityOnADealAlsoShowsOnItsAccountsTimeline() throws Exception {
        long acme = account(rep, "Acme");
        long deal = deal(rep, "Order", acme);
        post(rep, "/api/v1/activities", "{\"type\":\"CALL\",\"body\":\"Discussed pricing\",\"durationMin\":15,\"dealId\":%d}".formatted(deal))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accountId").value(acme))
                .andExpect(jsonPath("$.dealTitle").value("Order"));

        get(rep, "/api/v1/activities?accountId=" + acme).andExpect(jsonPath("$.items[0].body").value("Discussed pricing"));
        post(rep, "/api/v1/activities", "{\"type\":\"NOTE\",\"body\":\"Floating\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SUBJECT_REQUIRED"));
        post(rep, "/api/v1/activities", "{\"type\":\"CALL\",\"body\":\"Tomorrow\",\"accountId\":%d,\"occurredAt\":\"%s\"}"
                .formatted(acme, Instant.now().plus(1, ChronoUnit.DAYS)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("OCCURRED_IN_FUTURE"));
    }

    @Test
    void aNewOwnerSeesTheHistoryButOnlyTheAuthorCanEditIt() throws Exception {
        long acme = account(rep, "Acme");
        long note = id(post(rep, "/api/v1/activities", "{\"type\":\"NOTE\",\"body\":\"Likes blue\",\"accountId\":%d}".formatted(acme)));
        put(manager, "/api/v1/accounts/" + acme, "{\"version\":0,\"name\":\"Acme\",\"ownerId\":%d}".formatted(rahul.getId()))
                .andExpect(status().isOk());

        Session rahulSession = login("rahul@demo.test");
        get(rahulSession, "/api/v1/activities?accountId=" + acme).andExpect(jsonPath("$.items[0].body").value("Likes blue"));
        put(rahulSession, "/api/v1/activities/" + note, "{\"type\":\"NOTE\",\"body\":\"Rewritten\",\"accountId\":%d}".formatted(acme))
                .andExpect(status().isForbidden());
        get(outsider, "/api/v1/activities?accountId=" + acme).andExpect(status().isNotFound());
    }

    @Test
    void followUpsAreListedByWhenTheyAreDue() throws Exception {
        long acme = account(rep, "Acme");
        Instant now = Instant.now();
        task(rep, "Overdue call", now.minus(2, ChronoUnit.HOURS), acme);
        task(rep, "Next month", now.plus(30, ChronoUnit.DAYS), acme);
        long done = task(rep, "Already done", now.plus(1, ChronoUnit.DAYS), acme);
        post(rep, "/api/v1/tasks/" + done + "/complete", "").andExpect(status().isOk());
        post(rep, "/api/v1/tasks/" + done + "/complete", "").andExpect(status().isOk());

        assertThat(titles("OPEN")).containsExactly("Overdue call", "Next month");
        assertThat(titles("OVERDUE")).containsExactly("Overdue call");
        assertThat(titles("UPCOMING")).containsExactly("Next month");
        assertThat(titles("DONE")).containsExactly("Already done");
        assertThat(countEvents("TASK_COMPLETED")).isEqualTo(1);
        get(rep, "/api/v1/tasks?view=OVERDUE").andExpect(jsonPath("$.items[0].status").value("OVERDUE"));
    }

    @Test
    void movingTheDueTimeMeansTheOverdueAlertWillBeSentAgain() throws Exception {
        long acme = account(rep, "Acme");
        long task = task(rep, "Call back", Instant.now().minus(1, ChronoUnit.HOURS), acme);
        jdbc.update("UPDATE tasks SET overdue_notified_at = now() WHERE id = ?", task);

        put(rep, "/api/v1/tasks/" + task, "{\"version\":%d,\"title\":\"Call back\",\"dueAt\":\"%s\",\"accountId\":%d}"
                .formatted(version("tasks", task), Instant.now().plus(1, ChronoUnit.DAYS), acme))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT overdue_notified_at FROM tasks WHERE id = ?", Instant.class, task)).isNull();
    }

    @Test
    void deletingADealCancelsItsOpenFollowUpsAndRestoringBringsThemBack() throws Exception {
        long acme = account(rep, "Acme");
        long deal = deal(rep, "Order", acme);
        long open = id(post(rep, "/api/v1/tasks", "{\"title\":\"Send quote\",\"dueAt\":\"%s\",\"dealId\":%d}"
                .formatted(Instant.now().plus(1, ChronoUnit.DAYS), deal)).andExpect(status().isCreated()));
        long other = task(rep, "Unrelated", Instant.now().plus(1, ChronoUnit.DAYS), acme);
        delete(rep, "/api/v1/tasks/" + other).andExpect(status().isNoContent());

        delete(rep, "/api/v1/deals/" + deal).andExpect(status().isNoContent());
        get(rep, "/api/v1/tasks/" + open).andExpect(status().isNotFound());

        post(rep, "/api/v1/deals/" + deal + "/restore", "").andExpect(status().isOk());
        get(rep, "/api/v1/tasks/" + open).andExpect(status().isOk());
        // Deleted on its own, earlier: stays deleted
        get(rep, "/api/v1/tasks/" + other).andExpect(status().isNotFound());
    }

    @Test
    void whenARepLeavesTheirOpenWorkMovesButTheirWinsStayCredited() throws Exception {
        long acme = account(rep, "Acme");
        long open = deal(rep, "Open", acme);
        long won = deal(rep, "Won", acme);
        post(rep, "/api/v1/deals/" + won + "/stage", "{\"version\":0,\"stageId\":%d}".formatted(stage("Client")));
        task(rep, "Follow up", Instant.now().plus(1, ChronoUnit.DAYS), acme);

        post(manager, "/api/v1/handovers", "{\"fromUserId\":%d,\"toUserId\":%d}".formatted(priya.getId(), olu.getId()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_OWNER"));
        post(rep, "/api/v1/handovers", "{\"fromUserId\":%d,\"toUserId\":%d}".formatted(priya.getId(), rahul.getId()))
                .andExpect(status().isForbidden());
        post(manager, "/api/v1/handovers", "{\"fromUserId\":%d,\"toUserId\":%d}".formatted(priya.getId(), rahul.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts").value(1)).andExpect(jsonPath("$.openDeals").value(1))
                .andExpect(jsonPath("$.openTasks").value(1));

        assertThat(jdbc.queryForObject("SELECT owner_id FROM deals WHERE id = ?", Long.class, open)).isEqualTo(rahul.getId());
        assertThat(jdbc.queryForObject("SELECT owner_id FROM deals WHERE id = ?", Long.class, won)).isEqualTo(priya.getId());
        assertThat(jdbc.queryForObject("SELECT closed_by FROM deals WHERE id = ?", Long.class, won)).isEqualTo(priya.getId());
        assertThat(countEvents("RECORDS_HANDED_OVER")).isEqualTo(1);
    }

    private long task(Session s, String title, Instant due, long accountId) throws Exception {
        return id(post(s, "/api/v1/tasks", "{\"title\":\"%s\",\"dueAt\":\"%s\",\"accountId\":%d}".formatted(title, due, accountId))
                .andExpect(status().isCreated()));
    }

    private List<String> titles(String view) throws Exception {
        return read(get(rep, "/api/v1/tasks?view=" + view), "$.items[*].title");
    }
}
