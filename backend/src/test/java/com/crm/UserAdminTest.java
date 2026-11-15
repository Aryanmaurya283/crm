package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.identity.Role;
import com.crm.identity.Team;
import com.crm.identity.TeamRepository;
import com.crm.identity.User;
import com.crm.shared.tenancy.TenantContext;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class UserAdminTest extends IntegrationTest {

    @Autowired TeamRepository teams;

    User manager;
    User priya;
    User rahul;
    User outsider;
    Session admin;

    @BeforeEach
    void team() throws Exception {
        manager = createUser(demo, "Meera Manager", "meera@demo.test", Role.MANAGER, null);
        Team north = TenantContext.callAs(demo, () -> teams.saveAndFlush(new Team("North", manager.getId())));
        priya = createUser(demo, "Priya Rep", "priya@demo.test", Role.REP, north.getId());
        rahul = createUser(demo, "Rahul Rep", "rahul@demo.test", Role.REP, north.getId());
        outsider = createUser(demo, "Olu Rep", "olu@demo.test", Role.REP, null);
        admin = login("admin@demo.test");
    }

    @Test
    void onlyAdminsManageUsers() throws Exception {
        String newUser = "{\"name\":\"X\",\"email\":\"x@demo.test\",\"role\":\"REP\",\"password\":\"long-enough-1\"}";
        post(login("priya@demo.test"), "/api/v1/users", newUser)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        post(login("meera@demo.test"), "/api/v1/users", newUser).andExpect(status().isForbidden());
        post(admin, "/api/v1/users", newUser).andExpect(status().isCreated())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void eachRoleSeesOnlyThePeopleInItsScope() throws Exception {
        assertThat(IntegrationTest.<List<String>>read(get(admin, "/api/v1/users"), "$[*].email")).hasSize(5);
        assertThat(IntegrationTest.<List<String>>read(get(login("meera@demo.test"), "/api/v1/users"), "$[*].email"))
                .containsExactlyInAnyOrder("meera@demo.test", "priya@demo.test", "rahul@demo.test");
        Session priyaSession = login("priya@demo.test");
        assertThat(IntegrationTest.<List<String>>read(get(priyaSession, "/api/v1/users"), "$[*].email")).containsExactly("priya@demo.test");
        get(priyaSession, "/api/v1/users/" + rahul.getId()).andExpect(status().isNotFound());
    }

    @Test
    void creatingAUserIsValidatedAndAudited() throws Exception {
        post(admin, "/api/v1/users", "{\"name\":\"Dup\",\"email\":\"PRIYA@demo.test\",\"role\":\"REP\",\"password\":\"long-enough-1\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
        post(admin, "/api/v1/users", "{\"name\":\"Weak\",\"email\":\"weak@demo.test\",\"role\":\"REP\",\"password\":\"short\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("WEAK_PASSWORD"));

        post(admin, "/api/v1/users", "{\"name\":\"Kiran\",\"email\":\"kiran@demo.test\",\"role\":\"REP\",\"password\":\"long-enough-1\"}")
                .andExpect(status().isCreated());
        String payload = jdbc.queryForObject("SELECT payload::text FROM events WHERE type = 'USER_CREATED'", String.class);
        assertThat(payload).contains("kiran@demo.test").doesNotContain("long-enough-1");
        login(null, "kiran@demo.test", "long-enough-1").andExpect(status().isOk());
    }

    @Test
    void updatesRecordExactlyWhatChanged() throws Exception {
        put(admin, "/api/v1/users/" + priya.getId(), """
                {"version":0,"name":"Priya Sharma","role":"REP","teamId":%d,"active":true}
                """.formatted(priya.getTeamId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));

        String payload = jdbc.queryForObject("SELECT payload::text FROM events WHERE type = 'USER_UPDATED'", String.class);
        assertThat(payload).isEqualTo("{\"changes\": {\"name\": [\"Priya Rep\", \"Priya Sharma\"]}}");
    }

    @Test
    void editingAStaleCopyIsRejected() throws Exception {
        String update = "{\"version\":0,\"name\":\"%s\",\"role\":\"REP\",\"active\":true}";
        put(admin, "/api/v1/users/" + outsider.getId(), update.formatted("First edit")).andExpect(status().isOk());
        put(admin, "/api/v1/users/" + outsider.getId(), update.formatted("Second edit, same old version"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
    }

    @Test
    void deactivatingSomeoneLogsThemOutEverywhereAtOnce() throws Exception {
        Session rep = login("olu@demo.test");
        put(admin, "/api/v1/users/" + outsider.getId(), "{\"version\":0,\"name\":\"Olu Rep\",\"role\":\"REP\",\"active\":false}")
                .andExpect(status().isOk());

        get(rep, "/api/v1/auth/me").andExpect(status().isUnauthorized());
        refresh(rep.refreshCookie()).andExpect(status().isUnauthorized());
        login(null, "olu@demo.test", PASSWORD).andExpect(status().isUnauthorized());
        assertThat(countEvents("USER_DEACTIVATED")).isEqualTo(1);
    }

    @Test
    void adminsCannotLockThemselvesOut() throws Exception {
        put(admin, "/api/v1/users/" + demoAdminId, "{\"version\":0,\"name\":\"Demo Admin\",\"role\":\"REP\",\"active\":true}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SELF_LOCKOUT"));
        put(admin, "/api/v1/users/" + demoAdminId, "{\"version\":0,\"name\":\"Demo Admin\",\"role\":\"ADMIN\",\"active\":false}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SELF_LOCKOUT"));
    }

    @Test
    void roleChangesApplyToTheNextRequest() throws Exception {
        Session rep = login("olu@demo.test");
        post(rep, "/api/v1/teams", "{\"name\":\"Mine\"}").andExpect(status().isForbidden());
        put(admin, "/api/v1/users/" + outsider.getId(), "{\"version\":0,\"name\":\"Olu Rep\",\"role\":\"ADMIN\",\"active\":true}")
                .andExpect(status().isOk());
        post(rep, "/api/v1/teams", "{\"name\":\"Mine\"}").andExpect(status().isCreated());
    }

    @Test
    void adminPasswordResetEndsTheUsersSessions() throws Exception {
        Session rep = login("olu@demo.test");
        post(admin, "/api/v1/users/" + outsider.getId() + "/password", "{\"password\":\"temporary-pass-1\"}")
                .andExpect(status().isNoContent());
        get(rep, "/api/v1/auth/me").andExpect(status().isUnauthorized());
        login(null, "olu@demo.test", "temporary-pass-1").andExpect(status().isOk());
    }

    @Test
    void teamsNeedAUniqueNameAndARealManager() throws Exception {
        post(admin, "/api/v1/teams", "{\"name\":\"north\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TEAM_NAME_TAKEN"));
        post(admin, "/api/v1/teams", "{\"name\":\"South\",\"managerId\":%d}".formatted(outsider.getId()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_MANAGER"));
        post(admin, "/api/v1/teams", "{\"name\":\"South\",\"managerId\":%d}".formatted(manager.getId()))
                .andExpect(status().isCreated());
        assertThat(IntegrationTest.<List<String>>read(get(login("priya@demo.test"), "/api/v1/teams"), "$[*].name"))
                .containsExactly("North", "South");
    }
}
