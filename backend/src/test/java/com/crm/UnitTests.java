package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.crm.identity.AccessScope;
import com.crm.identity.PasswordPolicy;
import com.crm.identity.Permission;
import com.crm.identity.Role;
import com.crm.identity.security.AuthProperties;
import com.crm.identity.security.LoginThrottle;
import com.crm.shared.events.Changes;
import com.crm.shared.web.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class UnitTests {

    @Test
    void throttleLocksAfterMaxFailuresAndReleasesAfterTheWindow() {
        MutableClock clock = new MutableClock();
        LoginThrottle throttle = new LoginThrottle(new AuthProperties("x".repeat(32), Duration.ofMinutes(15),
                Duration.ofDays(14), true, List.of(), "demo", 3, Duration.ofMinutes(15)), clock);
        String key = LoginThrottle.key("demo", "A@x.test", "1.2.3.4");
        for (int i = 0; i < 3; i++) {
            assertThat(throttle.secondsUntilAllowed(key)).isZero();
            throttle.recordFailure(key);
        }
        assertThat(throttle.secondsUntilAllowed(key)).isBetween(890L, 900L);
        assertThat(throttle.secondsUntilAllowed(LoginThrottle.key("demo", "a@x.test", "5.6.7.8"))).isZero();
        clock.advance(Duration.ofMinutes(16));
        assertThat(throttle.secondsUntilAllowed(key)).isZero();
    }

    @Test
    void passwordPolicyIsAboutLengthAndBcryptsLimit() {
        PasswordPolicy.check("ten chars!", "a@x.test");
        assertThatThrownBy(() -> PasswordPolicy.check("nine char", null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> PasswordPolicy.check("é".repeat(37), null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> PasswordPolicy.check("Long@Email.test", "long@email.test")).isInstanceOf(ApiException.class);
    }

    @Test
    void changesKeepOnlyWhatDiffers() {
        Changes changes = new Changes();
        changes.track("name", "A", "B");
        changes.track("phone", null, null);
        changes.track("team", 1L, 1L);
        assertThat(changes.asPayload()).isEqualTo(Map.of("changes", Map.of("name", List.of("A", "B"))));
    }

    @Test
    void rolesGrantPermissionsNotTheOtherWayRound() {
        assertThat(Role.ADMIN.permissions()).containsExactlyInAnyOrder(Permission.values());
        assertThat(Role.REP.can(Permission.EXPORT_DATA)).isFalse();
        assertThat(Role.MANAGER.can(Permission.VIEW_TEAM_RECORDS)).isTrue();
        assertThat(Role.MANAGER.can(Permission.VIEW_ALL_RECORDS)).isFalse();
        assertThat(AccessScope.only(Set.of(1L, 2L)).includes(3L)).isFalse();
        assertThat(AccessScope.everyone().includes(3L)).isTrue();
    }

    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
