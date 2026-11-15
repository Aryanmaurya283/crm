package com.crm;

import static org.assertj.core.api.Assertions.assertThat;

import com.crm.domain.Role;
import com.crm.domain.User;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

class StatsTest extends IntegrationTest {

    @Test
    void dashboardsAddUpForTheTeamAndEachPerson() throws Exception {
        createUser("Admin", "admin@test.local", Role.ADMIN);
        User priya = createUser("Priya", "priya@test.local", Role.MARKETING);
        createUser("Rahul", "rahul@test.local", Role.MARKETING);
        String admin = login("admin@test.local");
        String p = login("priya@test.local");
        String r = login("rahul@test.local");

        createClient(p, "Lead A", "LEAD", 100_000);
        createClient(p, "Lead B", "LEAD", 50_000);
        long won = createClient(p, "Won C", "PROSPECT", 150_000);
        patch(p, "/api/clients/" + won + "/stage", "{\"stage\":\"CLIENT\",\"closedValue\":200000}");
        createClient(r, "Prospect D", "PROSPECT", 30_000);
        post(p, "/api/clients/" + won + "/activities", "{\"type\":\"CALL\",\"description\":\"Kick-off\"}");
        post(p, "/api/clients/" + won + "/activities", "{\"type\":\"MEETING\",\"description\":\"Onboarding\"}");

        String team = body(get(admin, "/api/admin/team"));
        assertThat(number(team, "$.pipeline.leads")).isEqualTo(2);
        assertThat(number(team, "$.pipeline.prospects")).isEqualTo(1);
        assertThat(number(team, "$.pipeline.clients")).isEqualTo(1);
        assertThat(number(team, "$.pipeline.pipelineValue")).isEqualTo(180_000);
        assertThat(number(team, "$.pipeline.revenueWon")).isEqualTo(200_000);
        assertThat(number(team, "$.pipeline.revenueThisMonth")).isEqualTo(200_000);
        assertThat(number(team, "$.pipeline.conversionRate")).isEqualTo(25.0);
        assertThat(number(team, "$.activity.today")).isEqualTo(2);
        assertThat(number(team, "$.activity.byType30Days.CALL")).isEqualTo(1);
        assertThat(number(team, "$.marketingPersons")).isEqualTo(2);
        assertThat((String) JsonPath.read(team, "$.leaderboard[0].name")).isEqualTo("Priya");
        assertThat(number(team, "$.monthlyRevenue[11].revenue")).isEqualTo(200_000);
        assertThat(number(team, "$.daily[13].count")).isEqualTo(2);

        String mine = body(get(p, "/api/stats/me"));
        assertThat(number(mine, "$.userId")).isEqualTo(priya.getId().doubleValue());
        assertThat(number(mine, "$.pipeline.conversionRate")).isEqualTo(33.3);
        assertThat(number(mine, "$.pipeline.pipelineValue")).isEqualTo(150_000);
        assertThat(number(mine, "$.weekly[7].count")).isEqualTo(2);
        assertThat((Object) JsonPath.read(mine, "$.lastActiveAt")).isNotNull();
    }

    @Test
    void emptyDatabaseGivesZerosNotErrors() throws Exception {
        createUser("Admin", "admin@test.local", Role.ADMIN);
        String admin = login("admin@test.local");

        String team = body(get(admin, "/api/admin/team"));
        assertThat(number(team, "$.pipeline.conversionRate")).isZero();
        assertThat(number(team, "$.pipeline.revenueWon")).isZero();
        assertThat((java.util.List<?>) JsonPath.read(team, "$.daily")).hasSize(14);
    }
}
