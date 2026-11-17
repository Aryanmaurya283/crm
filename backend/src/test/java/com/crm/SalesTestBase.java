package com.crm;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.identity.Role;
import com.crm.identity.Team;
import com.crm.identity.TeamRepository;
import com.crm.identity.User;
import com.crm.shared.tenancy.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A small sales team in the "demo" workspace: manager Meera leads Priya and Rahul (team North);
 * Olu is a rep in no team. Admin, Meera, Priya and Olu are logged in.
 */
abstract class SalesTestBase extends IntegrationTest {

    @Autowired TeamRepository teams;

    User meera;
    User priya;
    User rahul;
    User olu;
    Session admin;
    Session manager;
    Session rep;
    Session outsider;

    @BeforeEach
    void salesTeam() throws Exception {
        meera = createUser(demo, "Meera Manager", "meera@demo.test", Role.MANAGER, null);
        Team north = TenantContext.callAs(demo, () -> teams.saveAndFlush(new Team("North", meera.getId())));
        priya = createUser(demo, "Priya Rep", "priya@demo.test", Role.REP, north.getId());
        rahul = createUser(demo, "Rahul Rep", "rahul@demo.test", Role.REP, north.getId());
        olu = createUser(demo, "Olu Rep", "olu@demo.test", Role.REP, null);
        admin = login("admin@demo.test");
        manager = login("meera@demo.test");
        rep = login("priya@demo.test");
        outsider = login("olu@demo.test");
    }

    long account(Session s, String name) throws Exception {
        return id(post(s, "/api/v1/accounts", "{\"name\":\"%s\"}".formatted(name)).andExpect(status().isCreated()));
    }

    long contact(Session s, String json) throws Exception {
        return id(post(s, "/api/v1/contacts", json).andExpect(status().isCreated()));
    }

    long deal(Session s, String title, long accountId) throws Exception {
        return id(post(s, "/api/v1/deals", "{\"title\":\"%s\",\"amountMinor\":5000000,\"accountId\":%d}".formatted(title, accountId))
                .andExpect(status().isCreated()));
    }

    /** Stage ids of the default pipeline by name: Lead, Prospect, Client (won), Lost. */
    int stage(String name) {
        return jdbc.queryForObject("SELECT id FROM pipeline_stages WHERE tenant_id = ? AND name = ?", Integer.class, demo, name);
    }

    int lostReason(String name) {
        return jdbc.queryForObject("SELECT id FROM lost_reasons WHERE tenant_id = ? AND name = ?", Integer.class, demo, name);
    }

    int version(String table, long id) {
        return jdbc.queryForObject("SELECT version FROM " + table + " WHERE id = ?", Integer.class, id);
    }
}
