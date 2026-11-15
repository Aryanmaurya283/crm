package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.identity.Role;
import com.crm.identity.Team;
import com.crm.identity.TeamRepository;
import com.crm.identity.User;
import com.crm.shared.tenancy.TenantContext;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** One deployment can serve several companies; none of them may ever see another's data. */
class TenancyTest extends IntegrationTest {

    @Autowired TeamRepository teams;

    @Test
    void theSameEmailCanExistInTwoWorkspaces() throws Exception {
        createUser(demo, "Sam Demo", "sam@shared.test", Role.REP, null);
        createUser(other, "Sam Other", "sam@shared.test", Role.REP, null);

        get(login("sam@shared.test"), "/api/v1/auth/me")
                .andExpect(jsonPath("$.user.name").value("Sam Demo"))
                .andExpect(jsonPath("$.tenant.currency").value("INR"));
        get(loginTo("other", "sam@shared.test"), "/api/v1/auth/me")
                .andExpect(jsonPath("$.user.name").value("Sam Other"))
                .andExpect(jsonPath("$.tenant.currency").value("USD"));
        login("nope", "sam@shared.test", PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void anAdminCannotSeeOrTouchAnotherCompanysUsers() throws Exception {
        Session demoAdmin = login("admin@demo.test");
        List<String> emails = read(get(demoAdmin, "/api/v1/users"), "$[*].email");
        assertThat(emails).containsExactly("admin@demo.test");

        get(demoAdmin, "/api/v1/users/" + otherAdminId).andExpect(status().isNotFound());
        put(demoAdmin, "/api/v1/users/" + otherAdminId,
                "{\"version\":0,\"name\":\"Hacked\",\"role\":\"REP\",\"active\":false}")
                .andExpect(status().isNotFound());
        post(demoAdmin, "/api/v1/users/" + otherAdminId + "/password", "{\"password\":\"taken-over-123\"}")
                .andExpect(status().isNotFound());

        Team otherTeam = TenantContext.callAs(other, () -> teams.saveAndFlush(new Team("Other team", null)));
        post(demoAdmin, "/api/v1/users", """
                {"name":"New","email":"new@demo.test","role":"REP","teamId":%d,"password":"long-enough-1"}
                """.formatted(otherTeam.getId()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("UNKNOWN_TEAM"));

        String otherName = jdbc.queryForObject("SELECT name FROM users WHERE id = ?", String.class, otherAdminId);
        assertThat(otherName).isEqualTo("Other Admin");
    }

    @Test
    void repositoriesFailClosedWithoutATenant() {
        assertThat(users.findAll()).isEmpty();
        assertThat(users.findById(demoAdminId)).isEmpty();
        assertThat(TenantContext.callAs(demo, () -> users.findById(otherAdminId))).isEmpty();
        assertThat(TenantContext.callAs(TenantContext.SYSTEM, () -> users.findAll())).hasSize(2);

        assertThatThrownBy(() -> users.saveAndFlush(new User("Orphan", "orphan@x.test", Role.REP, "x")))
                .isInstanceOf(Exception.class);
    }

    @Test
    void everyWorkspaceGetsItsOwnDefaultSettings() {
        List<String> stages = jdbc.queryForList(
                "SELECT name FROM pipeline_stages WHERE tenant_id = ? ORDER BY position", String.class, demo);
        assertThat(stages).containsExactly("Lead", "Prospect", "Client", "Lost");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM lead_sources WHERE tenant_id = ?", Long.class, other)).isEqualTo(8);
    }
}
