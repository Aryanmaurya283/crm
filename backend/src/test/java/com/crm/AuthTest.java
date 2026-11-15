package com.crm;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.domain.Role;
import com.crm.domain.User;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

class AuthTest extends IntegrationTest {

    @Test
    void loginReturnsTokenAndProfile() throws Exception {
        createUser("Priya", "priya@test.local", Role.MARKETING);

        login("priya@test.local", PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.user.role").value("MARKETING"))
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSameAnswer() throws Exception {
        createUser("Priya", "priya2@test.local", Role.MARKETING);

        login("priya2@test.local", "wrong").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Wrong email or password"));
        login("nobody@test.local", "wrong").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Wrong email or password"));
    }

    @Test
    void apiRequiresAToken() throws Exception {
        get(null, "/api/clients").andExpect(status().isUnauthorized());
        get("not-a-jwt", "/api/clients").andExpect(status().isUnauthorized());
    }

    @Test
    void repeatedFailuresAreRateLimitedEvenWithTheRightPassword() throws Exception {
        // The limiter lives for the whole test run, so this email is used by no other test
        createUser("Target", "rate-limited@test.local", Role.MARKETING);

        for (int i = 0; i < 3; i++) {   // app.login.max-failures=3 in the test profile
            login("rate-limited@test.local", "guess" + i).andExpect(status().isUnauthorized());
        }
        login("rate-limited@test.local", PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void deactivationRevokesExistingTokensImmediately() throws Exception {
        createUser("Admin", "admin@test.local", Role.ADMIN);
        User priya = createUser("Priya", "priya3@test.local", Role.MARKETING);
        String admin = login("admin@test.local");
        String token = login("priya3@test.local");
        get(token, "/api/auth/me").andExpect(status().isOk());

        put(admin, "/api/users/" + priya.getId(),
                "{\"name\":\"Priya\",\"email\":\"priya3@test.local\",\"active\":false}").andExpect(status().isOk());

        get(token, "/api/auth/me").andExpect(status().isUnauthorized());
        login("priya3@test.local", PASSWORD).andExpect(status().isForbidden());
    }

    @Test
    void changingPasswordLogsOutOtherSessionsButKeepsThisOne() throws Exception {
        createUser("Ananya", "ananya@test.local", Role.MARKETING);
        String otherDevice = login("ananya@test.local");
        String thisDevice = login("ananya@test.local");

        String response = body(post(thisDevice, "/api/auth/password",
                "{\"currentPassword\":\"%s\",\"newPassword\":\"brand-new-pw\"}".formatted(PASSWORD))
                .andExpect(status().isOk()));
        String freshToken = JsonPath.read(response, "$.token");

        get(otherDevice, "/api/auth/me").andExpect(status().isUnauthorized());
        get(thisDevice, "/api/auth/me").andExpect(status().isUnauthorized());
        get(freshToken, "/api/auth/me").andExpect(status().isOk());
        login("ananya@test.local", "brand-new-pw").andExpect(status().isOk());
    }

    @Test
    void changingPasswordRequiresTheCurrentOne() throws Exception {
        createUser("Ananya", "ananya2@test.local", Role.MARKETING);
        String token = login("ananya2@test.local");

        post(token, "/api/auth/password", "{\"currentPassword\":\"wrong\",\"newPassword\":\"brand-new-pw\"}")
                .andExpect(status().isBadRequest());
    }
}
