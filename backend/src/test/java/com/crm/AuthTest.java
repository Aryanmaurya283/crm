package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.identity.Role;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

class AuthTest extends IntegrationTest {

    @Test
    void loginReturnsShortLivedAccessTokenAndHardenedRefreshCookie() throws Exception {
        MvcResult result = login(null, "admin@demo.test", PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn();
        String cookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(cookie).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/v1/auth");
        // Only the hash is stored, never the token itself
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE length(token_hash) = 32", Long.class)).isEqualTo(1);
        assertThat(users.findAll()).isEmpty(); // no tenant bound in the test thread: nothing visible
    }

    @Test
    void wrongPasswordAndUnknownEmailLookIdentical() throws Exception {
        String wrongPassword = body(login(null, "admin@demo.test", "not-the-password").andExpect(status().isUnauthorized()));
        String unknownEmail = body(login(null, "nobody@demo.test", "not-the-password").andExpect(status().isUnauthorized()));
        assertThat(wrongPassword).isEqualTo(unknownEmail).contains("BAD_CREDENTIALS");
        assertThat(countEvents("LOGIN_FAILED")).isEqualTo(1);
    }

    @Test
    void apiRequiresAValidAccessToken() throws Exception {
        Session s = login("admin@demo.test");
        get(s, "/api/v1/auth/me").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value("admin@demo.test"))
                .andExpect(jsonPath("$.tenant.slug").value("demo"))
                .andExpect(jsonPath("$.permissions", org.hamcrest.Matchers.hasItem("MANAGE_USERS")));

        mvc.perform(MockMvcRequestBuilders.get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        // Forge the token to claim another user id, keeping the original signature
        String[] parts = s.accessToken().split("\\.");
        String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
                .replaceFirst("\"sub\":\"\\d+\"", "\"sub\":\"" + otherAdminId + "\"");
        String forged = parts[0] + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(claims.getBytes(StandardCharsets.UTF_8)) + "." + parts[2];
        get(new Session(forged, null), "/api/v1/auth/me").andExpect(status().isUnauthorized());
    }

    @Test
    void refreshRotatesTheSessionToken() throws Exception {
        Session first = login("admin@demo.test");
        MvcResult refreshed = refresh(first.refreshCookie()).andExpect(status().isOk()).andReturn();
        Session second = session(refreshed);

        assertThat(second.refreshCookie()).isNotBlank().isNotEqualTo(first.refreshCookie());
        get(second, "/api/v1/auth/me").andExpect(status().isOk());
    }

    @Test
    void twoTabsRefreshingAtOnceStayLoggedIn() throws Exception {
        Session s = login("admin@demo.test");
        refresh(s.refreshCookie()).andExpect(status().isOk());
        // The second tab still sends the old cookie a moment later
        refresh(s.refreshCookie()).andExpect(status().isOk());
    }

    @Test
    void replayingAnOldTokenRevokesTheWholeSession() throws Exception {
        Session s = login("admin@demo.test");
        Session next = session(refresh(s.refreshCookie()).andExpect(status().isOk()).andReturn());
        // Well after the rotation, someone presents the old token: it was copied
        jdbc.update("UPDATE refresh_tokens SET revoked_at = now() - INTERVAL '1 minute' WHERE rotated");

        MvcResult replay = refresh(s.refreshCookie()).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_EXPIRED")).andReturn();
        assertThat(cookieValue(replay)).isEmpty();
        // The legitimate holder of the newest token is logged out too, and will notice
        refresh(next.refreshCookie()).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutEndsTheSessionEvenWithinTheRefreshGrace() throws Exception {
        Session s = login("admin@demo.test");
        Session next = session(refresh(s.refreshCookie()).andExpect(status().isOk()).andReturn());

        MvcResult out = mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/logout").cookie(new Cookie(COOKIE, next.refreshCookie())))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(cookieValue(out)).isEmpty();
        refresh(next.refreshCookie()).andExpect(status().isUnauthorized());
        refresh(s.refreshCookie()).andExpect(status().isUnauthorized());
    }

    @Test
    void cookieEndpointsRefuseForeignOrigins() throws Exception {
        Session s = login("admin@demo.test");
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/refresh").cookie(new Cookie(COOKIE, s.refreshCookie()))
                        .header(HttpHeaders.ORIGIN, "https://evil.example"))
                .andExpect(status().isForbidden());
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/refresh").cookie(new Cookie(COOKIE, s.refreshCookie()))
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173"))
                .andExpect(status().isOk());
    }

    @Test
    void repeatedFailuresAreThrottledEvenWithTheRightPassword() throws Exception {
        createUser(demo, "Target", "target@demo.test", Role.REP, null);
        for (int i = 0; i < 3; i++) {
            login(null, "target@demo.test", "wrong-password-" + i).andExpect(status().isUnauthorized());
        }
        login(null, "target@demo.test", PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
        // Another account from the same address is unaffected
        login(null, "admin@demo.test", PASSWORD).andExpect(status().isOk());
    }

    @Test
    void changingPasswordEndsEveryOtherSession() throws Exception {
        Session laptop = login("admin@demo.test");
        Session phone = login("admin@demo.test");

        post(laptop, "/api/v1/auth/password", "{\"currentPassword\":\"wrong-one-123\",\"newPassword\":\"brand-new-pass-1\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_CURRENT_PASSWORD"));
        post(laptop, "/api/v1/auth/password", "{\"currentPassword\":\"%s\",\"newPassword\":\"short\"}".formatted(PASSWORD))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("WEAK_PASSWORD"));

        Session renewed = session(post(laptop, "/api/v1/auth/password",
                "{\"currentPassword\":\"%s\",\"newPassword\":\"brand-new-pass-1\"}".formatted(PASSWORD))
                .andExpect(status().isOk()).andReturn());

        get(renewed, "/api/v1/auth/me").andExpect(status().isOk());
        get(laptop, "/api/v1/auth/me").andExpect(status().isUnauthorized());
        get(phone, "/api/v1/auth/me").andExpect(status().isUnauthorized());
        refresh(phone.refreshCookie()).andExpect(status().isUnauthorized());
        login(null, "admin@demo.test", "brand-new-pass-1").andExpect(status().isOk());
    }

    @Test
    void logoutEverywhereKillsIssuedAccessTokens() throws Exception {
        Session a = login("admin@demo.test");
        Session b = login("admin@demo.test");
        post(a, "/api/v1/auth/logout-everywhere", "").andExpect(status().isNoContent());
        get(b, "/api/v1/auth/me").andExpect(status().isUnauthorized());
        refresh(b.refreshCookie()).andExpect(status().isUnauthorized());
        assertThat(countEvents("SESSIONS_REVOKED")).isEqualTo(1);
    }

    @Test
    void passwordsAreStoredAsPrefixedBcrypt() {
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = 'admin@demo.test'", String.class);
        assertThat(hash).startsWith("{bcrypt}$2");
    }

    @Test
    void errorsUseOneProblemFormat() throws Exception {
        Session s = login("admin@demo.test");
        post(s, "/api/v1/users", "{\"name\":\"\",\"email\":\"not-an-email\",\"role\":\"REP\",\"password\":\"x\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.name").exists());
        post(s, "/api/v1/users", "{not json").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail", containsString("")));
    }
}
