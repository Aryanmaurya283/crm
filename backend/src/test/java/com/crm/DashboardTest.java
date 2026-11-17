package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;

class DashboardTest extends SalesTestBase {

    private final String thisMonth = YearMonth.now(ZoneId.of("Asia/Kolkata")).toString();

    @Test
    void eachPersonsMonthAgainstTheirTarget() throws Exception {
        long acme = account(rep, "Acme");
        long won = deal(rep, "Won", acme);
        post(rep, "/api/v1/deals/" + won + "/stage", "{\"version\":0,\"stageId\":%d}".formatted(stage("Client")));
        deal(rep, "Open", acme);
        post(rep, "/api/v1/activities", "{\"type\":\"CALL\",\"body\":\"Hi\",\"accountId\":%d}".formatted(acme));
        post(rep, "/api/v1/tasks", "{\"title\":\"Late\",\"dueAt\":\"%s\",\"accountId\":%d}"
                .formatted(Instant.now().minus(1, ChronoUnit.HOURS), acme));
        put(manager, "/api/v1/targets/%d?month=%s".formatted(priya.getId(), thisMonth), "{\"revenueMinor\":20000000,\"dealsWon\":3}")
                .andExpect(status().isOk());

        var dashboard = get(manager, "/api/v1/dashboard").andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.team.dealsWon").value(1))
                .andExpect(jsonPath("$.team.wonMinor").value(5000000))
                .andExpect(jsonPath("$.team.targetRevenueMinor").value(20000000));
        assertThat(IntegrationTest.<List<String>>read(dashboard, "$.people[*].name"))
                .containsExactly("Meera Manager", "Priya Rep", "Rahul Rep");
        get(manager, "/api/v1/dashboard")
                .andExpect(jsonPath("$.people[1].calls").value(1))
                .andExpect(jsonPath("$.people[1].dealsCreated").value(2))
                .andExpect(jsonPath("$.people[1].followUpsOverdue").value(1))
                .andExpect(jsonPath("$.people[1].openDeals").value(1))
                .andExpect(jsonPath("$.people[1].weightedPipelineMinor").value(500000))
                .andExpect(jsonPath("$.people[1].targetDealsWon").value(3));
    }

    @Test
    void aWinStaysWithWhoeverClosedItAfterReassignment() throws Exception {
        long acme = account(rep, "Acme");
        long won = deal(rep, "Won", acme);
        post(rep, "/api/v1/deals/" + won + "/stage", "{\"version\":0,\"stageId\":%d}".formatted(stage("Client")));
        put(manager, "/api/v1/deals/" + won, "{\"version\":1,\"title\":\"Won\",\"amountMinor\":5000000,\"accountId\":%d,\"ownerId\":%d}"
                .formatted(acme, rahul.getId())).andExpect(status().isOk());

        get(manager, "/api/v1/dashboard")
                .andExpect(jsonPath("$.people[?(@.name == 'Priya Rep')].dealsWon").value(1))
                .andExpect(jsonPath("$.people[?(@.name == 'Rahul Rep')].dealsWon").value(0));
    }

    @Test
    void monthsFollowTheCompanysTimeZoneNotTheServers() throws Exception {
        long won = deal(rep, "Won", account(rep, "Acme"));
        post(rep, "/api/v1/deals/" + won + "/stage", "{\"version\":0,\"stageId\":%d}".formatted(stage("Client")));
        // 31 Oct 19:00 UTC is already 1 Nov 00:30 in India
        jdbc.update("UPDATE deals SET closed_at = '2026-10-31T19:00:00Z' WHERE id = ?", won);

        get(rep, "/api/v1/dashboard?month=2026-11").andExpect(jsonPath("$.team.dealsWon").value(1));
        get(rep, "/api/v1/dashboard?month=2026-10").andExpect(jsonPath("$.team.dealsWon").value(0));
    }

    @Test
    void targetsAreSetByManagersForTheirTeamOnly() throws Exception {
        String body = "{\"revenueMinor\":100,\"dealsWon\":1}";
        put(rep, "/api/v1/targets/%d?month=%s".formatted(priya.getId(), thisMonth), body).andExpect(status().isForbidden());
        put(manager, "/api/v1/targets/%d?month=%s".formatted(meera.getId(), thisMonth), body).andExpect(status().isForbidden());
        put(manager, "/api/v1/targets/%d?month=%s".formatted(olu.getId(), thisMonth), body).andExpect(status().isNotFound());
        put(manager, "/api/v1/targets/%d?month=%s".formatted(priya.getId(), thisMonth), "{\"revenueMinor\":-1,\"dealsWon\":1}")
                .andExpect(status().isBadRequest());
        put(admin, "/api/v1/targets/%d?month=%s".formatted(meera.getId(), thisMonth), body).andExpect(status().isOk());
        // Setting it again replaces it
        put(admin, "/api/v1/targets/%d?month=%s".formatted(meera.getId(), thisMonth), "{\"revenueMinor\":200,\"dealsWon\":2}")
                .andExpect(status().isOk());

        get(manager, "/api/v1/targets?month=" + thisMonth)
                .andExpect(jsonPath("$[?(@.name == 'Meera Manager')].revenueMinor").value(200))
                .andExpect(jsonPath("$[?(@.name == 'Priya Rep')].revenueMinor").value((Object) null));
        assertThat(countEvents("TARGET_SET")).isEqualTo(2);
    }
}
