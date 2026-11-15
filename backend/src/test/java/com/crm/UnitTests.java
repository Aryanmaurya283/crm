package com.crm;

import static org.assertj.core.api.Assertions.assertThat;

import com.crm.security.LoginAttemptLimiter;
import com.crm.service.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Fast tests for pure logic, no Spring context. */
class UnitTests {

    @Nested
    class MoneyFormat {
        @Test
        void usesIndianDigitGrouping() {
            assertThat(Money.format(new BigDecimal("125000"))).isEqualTo("₹1,25,000");
            assertThat(Money.format(new BigDecimal("12500000.00"))).isEqualTo("₹1,25,00,000");
        }

        @Test
        void showsPaiseOnlyWhenPresent() {
            assertThat(Money.format(new BigDecimal("1234.50"))).isEqualTo("₹1,234.50");
            assertThat(Money.format(null)).isEqualTo("₹0");
        }
    }

    @Nested
    class LoginLimiter {
        /** A clock the test can move forward. */
        static class TestClock extends Clock {
            Instant now = Instant.parse("2026-01-01T00:00:00Z");
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now; }
        }

        final TestClock clock = new TestClock();
        final LoginAttemptLimiter limiter = new LoginAttemptLimiter(3, 15, clock);

        @Test
        void blocksAfterMaxFailuresUntilTheWindowPasses() {
            for (int i = 0; i < 3; i++) {
                assertThat(limiter.secondsUntilAllowed("a@x.com", "1.1.1.1")).isZero();
                limiter.recordFailure("a@x.com", "1.1.1.1");
            }
            assertThat(limiter.secondsUntilAllowed("A@X.com", "1.1.1.1")).isEqualTo(15 * 60);

            clock.now = clock.now.plus(Duration.ofMinutes(15)).plusSeconds(1);
            assertThat(limiter.secondsUntilAllowed("a@x.com", "1.1.1.1")).isZero();
        }

        @Test
        void otherIpsAndSuccessfulLoginsAreNotAffected() {
            for (int i = 0; i < 3; i++) {
                limiter.recordFailure("a@x.com", "1.1.1.1");
            }
            assertThat(limiter.secondsUntilAllowed("a@x.com", "2.2.2.2")).isZero();

            limiter.recordSuccess("a@x.com", "1.1.1.1");
            assertThat(limiter.secondsUntilAllowed("a@x.com", "1.1.1.1")).isZero();
        }
    }
}
