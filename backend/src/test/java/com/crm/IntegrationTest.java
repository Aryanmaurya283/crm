package com.crm;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.identity.Role;
import com.crm.identity.TenantProvisioner;
import com.crm.identity.TenantProvisioner.NewTenant;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.shared.tenancy.TenantContext;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Boots the whole application against a real PostgreSQL database (crm_test), so tests exercise the
 * actual SQL, migrations, partitions, security filters and transactions rather than mocks of them.
 * Every test starts with two empty workspaces: "demo" (the default) and "other".
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(RecordingMailer.Config.class)
public abstract class IntegrationTest {

    protected static final String PASSWORD = "correct-horse-1";
    protected static final String COOKIE = "pw_session";

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected UserRepository users;
    @Autowired protected PasswordEncoder encoder;
    @Autowired protected TenantProvisioner provisioner;
    @Autowired protected RecordingMailer mailer;

    /** Tenant ids and admin ids of the two workspaces. */
    protected int demo;
    protected int other;
    protected long demoAdminId;
    protected long otherAdminId;

    @BeforeEach
    void resetDatabase() {
        mailer.reset();
        jdbc.execute("""
                TRUNCATE events, email_outbox, refresh_tokens, monthly_targets, tasks, activities, deal_stage_changes, deals, contacts,
                         accounts, lost_reasons, lead_sources, pipeline_stages, pipelines, users, teams, tenants
                RESTART IDENTITY CASCADE
                """);
        var a = provisioner.provision(new NewTenant("Demo Co", "demo", "Asia/Kolkata", "INR", "en-IN",
                "Demo Admin", "admin@demo.test", PASSWORD));
        var b = provisioner.provision(new NewTenant("Other Co", "other", "UTC", "USD", "en-US",
                "Other Admin", "admin@other.test", PASSWORD));
        demo = a.tenantId();
        demoAdminId = a.adminId();
        other = b.tenantId();
        otherAdminId = b.adminId();
    }

    protected User createUser(int tenant, String name, String email, Role role, Long teamId) {
        return TenantContext.callAs(tenant, () -> {
            User user = new User(name, email, role, encoder.encode(PASSWORD));
            user.setTeamId(teamId);
            return users.saveAndFlush(user);
        });
    }

    /** A logged-in browser session: the access token and the refresh cookie. */
    protected record Session(String accessToken, String refreshCookie) {}

    protected Session login(String email) throws Exception {
        return session(login(null, email, PASSWORD).andExpect(status().isOk()).andReturn());
    }

    protected Session loginTo(String workspace, String email) throws Exception {
        return session(login(workspace, email, PASSWORD).andExpect(status().isOk()).andReturn());
    }

    protected ResultActions login(String workspace, String email, String password) throws Exception {
        String ws = workspace == null ? "" : "\"workspace\":\"%s\",".formatted(workspace);
        return mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{%s\"email\":\"%s\",\"password\":\"%s\"}".formatted(ws, email, password)));
    }

    protected ResultActions refresh(String refreshCookie) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/refresh").cookie(new Cookie(COOKIE, refreshCookie)));
    }

    protected static Session session(MvcResult result) throws Exception {
        String token = JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
        return new Session(token, cookieValue(result));
    }

    /** The refresh cookie value set by a response ("" when it was cleared). */
    protected static String cookieValue(MvcResult result) {
        String header = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        if (header == null || !header.startsWith(COOKIE + "=")) {
            return null;
        }
        return header.substring(COOKIE.length() + 1, header.indexOf(';'));
    }

    protected ResultActions get(Session s, String url) throws Exception {
        return mvc.perform(auth(MockMvcRequestBuilders.get(url), s));
    }

    protected ResultActions post(Session s, String url, String json) throws Exception {
        return mvc.perform(auth(MockMvcRequestBuilders.post(url), s).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected ResultActions put(Session s, String url, String json) throws Exception {
        return mvc.perform(auth(MockMvcRequestBuilders.put(url), s).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected ResultActions delete(Session s, String url) throws Exception {
        return mvc.perform(auth(MockMvcRequestBuilders.delete(url), s));
    }

    protected ResultActions upload(Session s, String url, String csv) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.multipart(url)
                .file(new MockMultipartFile("file", "contacts.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken()));
    }

    /** The {@code id} of the record a create returned. */
    protected static long id(ResultActions result) throws Exception {
        return ((Number) read(result, "$.id")).longValue();
    }

    protected static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    protected static <T> T read(ResultActions result, String path) throws Exception {
        return JsonPath.read(body(result), path);
    }

    protected long countEvents(String type) {
        return jdbc.queryForObject("SELECT count(*) FROM events WHERE type = CAST(? AS event_type)", Long.class, type);
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, Session s) {
        return s == null ? request : request.header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken());
    }
}
