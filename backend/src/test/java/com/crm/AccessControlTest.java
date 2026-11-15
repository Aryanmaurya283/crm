package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.domain.Role;
import com.crm.domain.User;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Marketing persons must only ever reach their own clients; admin features stay admin-only. */
class AccessControlTest extends IntegrationTest {

    User priya;
    User rahul;
    String admin;
    String priyaToken;
    String rahulToken;

    @BeforeEach
    void setUp() throws Exception {
        createUser("Admin", "admin@test.local", Role.ADMIN);
        priya = createUser("Priya", "priya@test.local", Role.MARKETING);
        rahul = createUser("Rahul", "rahul@test.local", Role.MARKETING);
        admin = login("admin@test.local");
        priyaToken = login("priya@test.local");
        rahulToken = login("rahul@test.local");
    }

    @Test
    void marketingPersonListsOnlyTheirOwnClients() throws Exception {
        createClient(priyaToken, "Priya's lead", "LEAD", 1000);
        createClient(rahulToken, "Rahul's lead", "LEAD", 1000);

        List<String> names = JsonPath.read(body(get(priyaToken, "/api/clients")), "$[*].name");
        assertThat(names).containsExactly("Priya's lead");

        // Asking for someone else's clients by owner filter is ignored, not honoured
        names = JsonPath.read(body(get(priyaToken, "/api/clients?ownerId=" + rahul.getId())), "$[*].name");
        assertThat(names).containsExactly("Priya's lead");

        List<String> all = JsonPath.read(body(get(admin, "/api/clients")), "$[*].name");
        assertThat(all).containsExactlyInAnyOrder("Priya's lead", "Rahul's lead");
    }

    @Test
    void someoneElsesClientLooksLikeItDoesNotExist() throws Exception {
        long rahuls = createClient(rahulToken, "Rahul's lead", "LEAD", 1000);

        // 404 rather than 403, so ids of other people's clients can't be probed
        get(priyaToken, "/api/clients/" + rahuls).andExpect(status().isNotFound());
        put(priyaToken, "/api/clients/" + rahuls, "{\"name\":\"Hijacked\"}").andExpect(status().isNotFound());
        patch(priyaToken, "/api/clients/" + rahuls + "/stage", "{\"stage\":\"CLIENT\"}").andExpect(status().isNotFound());
        post(priyaToken, "/api/clients/" + rahuls + "/activities", "{\"type\":\"CALL\",\"description\":\"x\"}")
                .andExpect(status().isNotFound());
        get(priyaToken, "/api/clients/" + rahuls + "/timeline").andExpect(status().isNotFound());
    }

    @Test
    void adminFeaturesAreForbiddenToMarketing() throws Exception {
        long own = createClient(priyaToken, "Mine", "LEAD", 1000);

        get(priyaToken, "/api/admin/team").andExpect(status().isForbidden());
        get(priyaToken, "/api/users").andExpect(status().isForbidden());
        get(priyaToken, "/api/admin/users/" + rahul.getId() + "/stats").andExpect(status().isForbidden());
        patch(priyaToken, "/api/clients/" + own + "/owner", "{\"ownerId\":" + rahul.getId() + "}")
                .andExpect(status().isForbidden());
        delete(priyaToken, "/api/clients/" + own).andExpect(status().isForbidden());
    }

    @Test
    void marketingCannotCreateClientsForSomeoneElse() throws Exception {
        post(priyaToken, "/api/clients", "{\"name\":\"Sneaky\",\"ownerId\":" + rahul.getId() + "}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerId").value(priya.getId()));
    }

    @Test
    void marketingFeedShowsOnlyTheirOwnActions() throws Exception {
        createClient(priyaToken, "Priya's lead", "LEAD", 1000);
        createClient(rahulToken, "Rahul's lead", "LEAD", 1000);

        List<String> actors = JsonPath.read(body(get(priyaToken, "/api/events?userId=" + rahul.getId())), "$[*].actorName");
        assertThat(actors).isNotEmpty().allMatch("Priya"::equals);
    }

    @Test
    void adminCanReassignAndTheNewOwnerGetsAccess() throws Exception {
        long id = createClient(priyaToken, "Moving client", "PROSPECT", 5000);

        patch(admin, "/api/clients/" + id + "/owner", "{\"ownerId\":" + rahul.getId() + "}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.ownerName").value("Rahul"));

        get(rahulToken, "/api/clients/" + id).andExpect(status().isOk());
        get(priyaToken, "/api/clients/" + id).andExpect(status().isNotFound());
    }
}
