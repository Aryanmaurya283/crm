package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.domain.Role;
import com.crm.domain.User;
import com.crm.live.OverdueFollowUpJob;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Lead sources, date ranges, targets, CSV import/export, notifications and quick search. */
class FeaturesTest extends IntegrationTest {

    @Autowired OverdueFollowUpJob overdueJob;

    User priya;
    User rahul;
    String admin;
    String p;
    String r;
    final String today = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString();

    @BeforeEach
    void setUp() throws Exception {
        createUser("Admin", "admin@test.local", Role.ADMIN);
        priya = createUser("Priya", "priya@test.local", Role.MARKETING);
        rahul = createUser("Rahul", "rahul@test.local", Role.MARKETING);
        admin = login("admin@test.local");
        p = login("priya@test.local");
        r = login("rahul@test.local");
    }

    long client(String token, String name, String stage, String source, long value) throws Exception {
        String json = body(post(token, "/api/clients", """
                {"name":"%s","stage":"%s","source":"%s","expectedValue":%d}""".formatted(name, stage, source, value))
                .andExpect(status().isCreated()));
        return ((Number) JsonPath.read(json, "$.id")).longValue();
    }

    @Nested
    class SourcesAndPeriods {
        @Test
        void sourceReportShowsWhichChannelBringsWins() throws Exception {
            long a = client(p, "A", "PROSPECT", "REFERRAL", 100_000);
            client(p, "B", "LEAD", "REFERRAL", 50_000);
            client(r, "C", "LEAD", "WEBSITE", 20_000);
            patch(p, "/api/clients/" + a + "/stage", "{\"stage\":\"CLIENT\",\"closedValue\":120000}");

            String team = body(get(admin, "/api/admin/team?from=" + today + "&to=" + today));
            assertThat((List<?>) JsonPath.read(team, "$.sources")).hasSize(2);
            assertThat((String) JsonPath.read(team, "$.sources[0].source")).isEqualTo("REFERRAL");
            assertThat(number(team, "$.sources[0].leads")).isEqualTo(2);
            assertThat(number(team, "$.sources[0].won")).isEqualTo(1);
            assertThat(number(team, "$.sources[0].conversionRate")).isEqualTo(50.0);
            assertThat(number(team, "$.sources[0].revenue")).isEqualTo(120_000);

            assertThat(number(team, "$.period.newClients")).isEqualTo(3);
            assertThat(number(team, "$.period.conversions")).isEqualTo(1);
            assertThat(number(team, "$.period.revenue")).isEqualTo(120_000);
            assertThat((String) JsonPath.read(team, "$.leaderboard[0].name")).isEqualTo("Priya");

            // A range in the past contains none of today's work
            String old = body(get(admin, "/api/admin/team?from=2020-01-01&to=2020-01-31"));
            assertThat(number(old, "$.period.newClients")).isZero();
            assertThat((List<?>) JsonPath.read(old, "$.periodActivity")).hasSize(31);
        }

        @Test
        void longRangesAreBucketedByWeekOrMonth() throws Exception {
            String year = body(get(admin, "/api/admin/team?from=2025-01-01&to=2025-12-31"));
            assertThat((String) JsonPath.read(year, "$.periodActivity[0].label")).startsWith("Wk ");
            String twoYears = body(get(admin, "/api/admin/team?from=2024-01-01&to=2025-12-31"));
            assertThat((List<?>) JsonPath.read(twoYears, "$.periodActivity")).hasSize(24);
        }

        @Test
        void invalidRangesAreRejected() throws Exception {
            get(admin, "/api/admin/team?from=2026-02-01&to=2026-01-01").andExpect(status().isBadRequest());
            get(admin, "/api/admin/team?from=2026-02-01").andExpect(status().isBadRequest());
            get(admin, "/api/admin/team?from=not-a-date&to=2026-01-01").andExpect(status().isBadRequest());
        }
    }

    @Nested
    class Targets {
        @Test
        void progressCountsThisMonthsWins() throws Exception {
            String month = YearMonth.now(ZoneId.of("Asia/Kolkata")).toString();
            put(admin, "/api/admin/targets/" + priya.getId(),
                    "{\"month\":\"%s\",\"revenueTarget\":500000,\"conversionsTarget\":2}".formatted(month))
                    .andExpect(status().isOk());
            long won = client(p, "Big deal", "PROSPECT", "EVENT", 200_000);
            patch(p, "/api/clients/" + won + "/stage", "{\"stage\":\"CLIENT\"}");

            String list = body(get(admin, "/api/admin/targets?month=" + month));
            List<Map<String, Object>> rows = JsonPath.read(list, "$[?(@.name == 'Priya')].progress");
            assertThat(((Number) rows.get(0).get("revenueTarget")).doubleValue()).isEqualTo(500_000);
            assertThat(((Number) rows.get(0).get("revenueAchieved")).doubleValue()).isEqualTo(200_000);
            assertThat(((Number) rows.get(0).get("conversionsAchieved")).longValue()).isEqualTo(1);

            String mine = body(get(p, "/api/stats/me"));
            assertThat(number(mine, "$.target.revenueTarget")).isEqualTo(500_000);

            // Saving again updates rather than duplicating
            put(admin, "/api/admin/targets/" + priya.getId(),
                    "{\"month\":\"%s\",\"revenueTarget\":600000,\"conversionsTarget\":3}".formatted(month))
                    .andExpect(jsonPath("$.progress.revenueTarget").value(600000.0));
            assertThat(jdbc.queryForObject("select count(*) from monthly_targets", Integer.class)).isEqualTo(1);
        }

        @Test
        void onlyAdminsSetTargetsAndInputIsValidated() throws Exception {
            put(p, "/api/admin/targets/" + priya.getId(), "{\"month\":\"2026-11\",\"revenueTarget\":1,\"conversionsTarget\":1}")
                    .andExpect(status().isForbidden());
            put(admin, "/api/admin/targets/" + priya.getId(), "{\"month\":\"Nov\",\"revenueTarget\":1,\"conversionsTarget\":1}")
                    .andExpect(status().isBadRequest());
            put(admin, "/api/admin/targets/" + priya.getId(), "{\"month\":\"2026-11\",\"revenueTarget\":-1,\"conversionsTarget\":1}")
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    class Csv {
        @Test
        void exportHasOnlyYourClientsAndNeutralisesFormulas() throws Exception {
            client(p, "=HYPERLINK(\\\"http://evil\\\")", "LEAD", "WEBSITE", 1_000);
            client(r, "Rahul's client", "LEAD", "OTHER", 1_000);
            put(p, "/api/clients/1", "{\"name\":\"=HYPERLINK(\\\"http://evil\\\")\",\"phone\":\"+91 98765 43210\"}");

            ResultActions result = get(p, "/api/clients/export.csv");
            result.andExpect(status().isOk());
            assertThat(result.andReturn().getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains("attachment");
            String csv = new String(result.andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);

            assertThat(csv).startsWith("﻿Name,Company,Email,Phone");
            assertThat(csv).contains("'=HYPERLINK").contains("+91 98765 43210").doesNotContain("Rahul's client");
        }

        @Test
        void importAddsGoodRowsAndExplainsBadOnes() throws Exception {
            client(p, "Existing", "LEAD", "OTHER", 0);
            put(p, "/api/clients/1", "{\"name\":\"Existing\",\"email\":\"taken@x.com\"}");
            String file = "﻿" + """
                    full name,EMAIL,Mobile,Status,Lead Source,Deal Value,Notes
                    Asha,asha@x.com,98765 00001,Lead,Walk-in,"₹1,50,000",first
                    ,nobody@x.com,,Lead,,,missing name
                    Bad Email,not-an-email,,Lead,,,
                    Dup,TAKEN@x.com,,Lead,,,
                    Won Co,won@x.com,+91 98765 00002,Client,Referral,25000,
                    Dup Phone,,9876500001,Lead,,,
                    Odd Source,odd@x.com,,Lead,Carrier pigeon,,
                    """;

            String result = body(upload(p, file, null).andExpect(status().isOk()));
            assertThat(number(result, "$.imported")).isEqualTo(2);
            assertThat(number(result, "$.skipped")).isEqualTo(5);
            List<String> messages = JsonPath.read(result, "$.errors[*].message");
            assertThat(messages).anyMatch(m -> m.contains("Name is missing"))
                    .anyMatch(m -> m.contains("not a valid email"))
                    .anyMatch(m -> m.contains("taken@x.com already exists") || m.contains("TAKEN@x.com already exists"))
                    .anyMatch(m -> m.contains("phone"))
                    .anyMatch(m -> m.contains("Unknown source"));
            assertThat(number(result, "$.errors[0].line")).isEqualTo(3);

            String asha = body(get(p, "/api/clients?q=asha"));
            assertThat(number(asha, "$[0].expectedValue")).isEqualTo(150_000);
            assertThat((String) JsonPath.read(asha, "$[0].source")).isEqualTo("WALK_IN");
            String won = body(get(p, "/api/clients?q=won co"));
            assertThat(number(won, "$[0].closedValue")).isEqualTo(25_000);
        }

        @Test
        void adminImportAssignsOwnersAndNotifiesThem() throws Exception {
            String file = """
                    Name,Owner email
                    For Rahul,rahul@test.local
                    No owner,
                    Wrong owner,admin@test.local
                    """;
            String result = body(upload(admin, file, null).andExpect(status().isOk()));
            assertThat(number(result, "$.imported")).isEqualTo(1);
            assertThat(number(result, "$.skipped")).isEqualTo(2);
            assertThat(number(body(get(r, "/api/notifications")), "$.unread")).isEqualTo(1);

            String withDefault = body(upload(admin, "Name\nDefaulted\n", priya.getId()));
            assertThat(number(withDefault, "$.imported")).isEqualTo(1);
        }

        @Test
        void fileWithoutANameColumnIsRejected() throws Exception {
            upload(p, "Email\na@b.com\n", null).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Name")));
        }

        private ResultActions upload(String token, String content, Long ownerId) throws Exception {
            var request = MockMvcRequestBuilders.multipart("/api/clients/import")
                    .file(new MockMultipartFile("file", "leads.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8)))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
            if (ownerId != null) {
                request.param("ownerId", ownerId.toString());
            }
            return mvc.perform(request);
        }
    }

    @Nested
    class Notifications {
        @Test
        void reassignmentAndAdminChangesNotifyTheRightPeople() throws Exception {
            long id = client(p, "Acme", "PROSPECT", "OTHER", 10_000);

            patch(admin, "/api/clients/" + id + "/owner", "{\"ownerId\":" + rahul.getId() + "}");
            assertThat((String) JsonPath.read(body(get(r, "/api/notifications")), "$.items[0].type")).isEqualTo("CLIENT_ASSIGNED");
            assertThat((String) JsonPath.read(body(get(p, "/api/notifications")), "$.items[0].type")).isEqualTo("CLIENT_REASSIGNED_AWAY");

            patch(admin, "/api/clients/" + id + "/stage", "{\"stage\":\"CLIENT\"}");
            String rahuls = body(get(r, "/api/notifications"));
            assertThat((String) JsonPath.read(rahuls, "$.items[0].type")).isEqualTo("CLIENT_CHANGED");
            assertThat((String) JsonPath.read(rahuls, "$.items[0].link")).isEqualTo("/clients/" + id);
        }

        @Test
        void adminsHearAboutWonDeals() throws Exception {
            long id = client(p, "Acme", "PROSPECT", "OTHER", 10_000);
            patch(p, "/api/clients/" + id + "/stage", "{\"stage\":\"CLIENT\"}");

            String inbox = body(get(admin, "/api/notifications"));
            assertThat((String) JsonPath.read(inbox, "$.items[0].type")).isEqualTo("DEAL_WON");
            assertThat((String) JsonPath.read(inbox, "$.items[0].title")).isEqualTo("Priya won Acme");
            // The person who did it isn't notified about their own action
            assertThat(number(body(get(p, "/api/notifications")), "$.unread")).isZero();
        }

        @Test
        void readStateIsPersonal() throws Exception {
            long id = client(p, "Acme", "LEAD", "OTHER", 0);
            patch(admin, "/api/clients/" + id + "/stage", "{\"stage\":\"PROSPECT\"}");
            long notificationId = ((Number) JsonPath.read(body(get(p, "/api/notifications")), "$.items[0].id")).longValue();

            post(r, "/api/notifications/" + notificationId + "/read", "{}").andExpect(status().isNotFound());
            post(p, "/api/notifications/" + notificationId + "/read", "{}").andExpect(status().isNoContent());
            assertThat(number(body(get(p, "/api/notifications")), "$.unread")).isZero();
        }

        @Test
        void overdueFollowUpsAreAnnouncedExactlyOnce() throws Exception {
            long id = client(p, "Acme", "LEAD", "OTHER", 0);
            post(p, "/api/clients/" + id + "/follow-ups", "{\"title\":\"Call back\",\"dueAt\":\"2020-01-01T10:00:00Z\"}");

            overdueJob.notifyNewlyOverdue();
            overdueJob.notifyNewlyOverdue();

            String inbox = body(get(p, "/api/notifications"));
            assertThat(number(inbox, "$.unread")).isEqualTo(1);
            assertThat((String) JsonPath.read(inbox, "$.items[0].title")).isEqualTo("Follow-up overdue: Acme");

            post(p, "/api/notifications/read-all", "{}");
            assertThat(number(body(get(p, "/api/notifications")), "$.unread")).isZero();
        }
    }

    @Nested
    class QuickSearch {
        @Test
        void findsOnlyWhatYouMaySee() throws Exception {
            client(p, "Mehta Textiles", "LEAD", "OTHER", 0);
            client(r, "Mehta Steel", "LEAD", "OTHER", 0);

            String mine = body(get(p, "/api/search?q=mehta"));
            assertThat((List<String>) JsonPath.read(mine, "$.clients[*].name")).containsExactly("Mehta Textiles");
            assertThat((List<?>) JsonPath.read(mine, "$.people")).isEmpty();

            String all = body(get(admin, "/api/search?q=mehta"));
            assertThat((List<?>) JsonPath.read(all, "$.clients")).hasSize(2);
            assertThat((List<String>) JsonPath.read(body(get(admin, "/api/search?q=rahul")), "$.people[*].name")).containsExactly("Rahul");
        }

        @Test
        void wildcardsAreTreatedAsText() throws Exception {
            client(p, "50% Discount Store", "LEAD", "OTHER", 0);
            client(p, "Plain Store", "LEAD", "OTHER", 0);

            assertThat((List<String>) JsonPath.read(search(p, "50%"), "$.clients[*].name"))
                    .containsExactly("50% Discount Store");
            assertThat((List<?>) JsonPath.read(search(p, "%"), "$.clients")).hasSize(1);
            assertThat((List<?>) JsonPath.read(search(p, "_"), "$.clients")).isEmpty();
        }

        private String search(String token, String q) throws Exception {
            return mvc.perform(MockMvcRequestBuilders.get("/api/search").param("q", q)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn().getResponse().getContentAsString();
        }
    }
}
