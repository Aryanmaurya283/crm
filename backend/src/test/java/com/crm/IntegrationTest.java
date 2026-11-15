package com.crm;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.domain.Role;
import com.crm.domain.User;
import com.crm.repo.UserRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Boots the whole application against the real PostgreSQL test database (crm_test), so tests cover
 * the actual SQL, migrations, security filters and transactions — not mocks of them. Every test
 * starts from empty tables.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTest {

    protected static final String PASSWORD = "secret123";

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected UserRepository users;
    @Autowired protected PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetDatabase() {
        jdbc.execute("TRUNCATE events, follow_ups, activities, clients, users RESTART IDENTITY CASCADE");
    }

    protected User createUser(String name, String email, Role role) {
        User user = new User();
        user.setName(name);
        user.setEmail(email);
        user.setRole(role);
        user.changePassword(passwordEncoder.encode(PASSWORD));
        return users.save(user);
    }

    protected String login(String email) throws Exception {
        String body = login(email, PASSWORD).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    protected ResultActions login(String email, String password) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)));
    }

    protected ResultActions get(String token, String url) throws Exception {
        return mvc.perform(auth(MockMvcRequestBuilders.get(url), token));
    }

    protected ResultActions post(String token, String url, String json) throws Exception {
        return mvc.perform(auth(MockMvcRequestBuilders.post(url), token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected ResultActions put(String token, String url, String json) throws Exception {
        return mvc.perform(auth(MockMvcRequestBuilders.put(url), token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected ResultActions patch(String token, String url, String json) throws Exception {
        return mvc.perform(auth(MockMvcRequestBuilders.patch(url), token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected ResultActions delete(String token, String url) throws Exception {
        return mvc.perform(auth(MockMvcRequestBuilders.delete(url), token));
    }

    /** Creates a client through the API and returns its id. */
    protected long createClient(String token, String name, String stage, long expectedValue) throws Exception {
        String body = post(token, "/api/clients",
                "{\"name\":\"%s\",\"stage\":\"%s\",\"expectedValue\":%d}".formatted(name, stage, expectedValue))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    protected static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    protected static double number(String json, String path) {
        return ((Number) JsonPath.read(json, path)).doubleValue();
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
        return token == null ? request : request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
}
