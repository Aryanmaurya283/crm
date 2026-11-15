package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.domain.Role;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PipelineTest extends IntegrationTest {

    String token;

    @BeforeEach
    void setUp() throws Exception {
        createUser("Priya", "priya@test.local", Role.MARKETING);
        token = login("priya@test.local");
    }

    @Test
    void convertingToClientRecordsClosedValueDateAndHistory() throws Exception {
        long id = createClient(token, "Acme", "LEAD", 100_000);
        patch(token, "/api/clients/" + id + "/stage", "{\"stage\":\"PROSPECT\"}").andExpect(status().isOk());

        patch(token, "/api/clients/" + id + "/stage", "{\"stage\":\"CLIENT\",\"closedValue\":120000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("CLIENT"))
                .andExpect(jsonPath("$.closedValue").value(120000.0))
                .andExpect(jsonPath("$.convertedAt").isNotEmpty());

        List<String> history = JsonPath.read(body(get(token, "/api/clients/" + id + "/timeline")), "$[*].message");
        assertThat(history).containsExactly(
                "moved Acme from Prospect to Client — won ₹1,20,000",
                "moved Acme from Lead to Prospect",
                "added lead Acme (₹1,00,000)");
    }

    @Test
    void convertingWithoutAValueUsesTheExpectedValue() throws Exception {
        long id = createClient(token, "Beta", "PROSPECT", 75_000);

        patch(token, "/api/clients/" + id + "/stage", "{\"stage\":\"CLIENT\"}")
                .andExpect(jsonPath("$.closedValue").value(75000.0));
    }

    @Test
    void movingBackOutOfClientClearsTheWin() throws Exception {
        long id = createClient(token, "Gamma", "PROSPECT", 10_000);
        patch(token, "/api/clients/" + id + "/stage", "{\"stage\":\"CLIENT\"}");

        patch(token, "/api/clients/" + id + "/stage", "{\"stage\":\"PROSPECT\"}")
                .andExpect(jsonPath("$.closedValue").doesNotExist())
                .andExpect(jsonPath("$.convertedAt").doesNotExist());
    }

    @Test
    void savingAStaleCopyIsRejectedInsteadOfOverwriting() throws Exception {
        long id = createClient(token, "Delta", "LEAD", 1_000);

        // Two people open the client at version 0; the first save wins
        put(token, "/api/clients/" + id, "{\"name\":\"Delta Ltd\",\"version\":0}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        put(token, "/api/clients/" + id, "{\"name\":\"Delta Inc\",\"version\":0}")
                .andExpect(status().isConflict());

        get(token, "/api/clients/" + id).andExpect(jsonPath("$.name").value("Delta Ltd"));
    }

    @Test
    void dealValueChangesAreLogged() throws Exception {
        long id = createClient(token, "Epsilon", "LEAD", 50_000);

        put(token, "/api/clients/" + id, "{\"name\":\"Epsilon\",\"expectedValue\":80000}").andExpect(status().isOk());

        List<String> types = JsonPath.read(body(get(token, "/api/clients/" + id + "/timeline")), "$[*].type");
        assertThat(types).containsExactly("DEAL_UPDATED", "CLIENT_CREATED");
    }

    @Test
    void invalidInputIsRejectedWithAReason() throws Exception {
        post(token, "/api/clients", "{\"name\":\"\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("name must not be blank"));
        post(token, "/api/clients", "{\"name\":\"X\",\"expectedValue\":-5}").andExpect(status().isBadRequest());
        post(token, "/api/clients", "{\"name\":\"X\",\"stage\":\"WON\"}").andExpect(status().isBadRequest());
    }

    @Test
    void followUpsCanBeScheduledAndCompleted() throws Exception {
        long id = createClient(token, "Zeta", "LEAD", 1_000);
        String created = body(post(token, "/api/clients/" + id + "/follow-ups",
                "{\"title\":\"Call back\",\"dueAt\":\"2020-01-01T10:00:00Z\"}").andExpect(status().isCreated()));
        long followUpId = ((Number) JsonPath.read(created, "$.id")).longValue();

        get(token, "/api/follow-ups").andExpect(jsonPath("$[0].overdue").value(true));
        patch(token, "/api/follow-ups/" + followUpId + "/done", "{}").andExpect(jsonPath("$.done").value(true));
        get(token, "/api/follow-ups").andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void feedPagesBackwardsWithoutGapsOrRepeats() throws Exception {
        for (int i = 0; i < 5; i++) {
            createClient(token, "Client " + i, "LEAD", 1_000);
        }
        String first = body(get(token, "/api/events?limit=3"));
        List<Integer> page1 = JsonPath.read(first, "$[*].id");
        String lastTime = JsonPath.read(first, "$[2].createdAt");

        List<Integer> page2 = JsonPath.read(body(get(token,
                "/api/events?limit=3&beforeTime=" + lastTime + "&beforeId=" + page1.get(2))), "$[*].id");

        // 6 events in total: the login plus 5 clients created
        assertThat(page1).hasSize(3);
        assertThat(page2).hasSize(3).doesNotContainAnyElementsOf(page1);
    }
}
