package com.crm.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Slows down password guessing: after {@code max-failures} failed logins for the same email from the
 * same IP inside the window, further attempts are refused until the oldest failure ages out.
 *
 * <p>Keyed by email + IP rather than email alone, so an attacker cannot lock a real user out from
 * elsewhere. State is in memory: fine for a single instance; with several instances behind a load
 * balancer this would move to Redis (or the gateway's rate limiter).
 */
@Component
public class LoginAttemptLimiter {

    private static final int MAX_TRACKED_KEYS = 10_000;

    private final int maxFailures;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

    public LoginAttemptLimiter(@Value("${app.login.max-failures}") int maxFailures,
                               @Value("${app.login.lockout-minutes}") long lockoutMinutes,
                               Clock clock) {
        this.maxFailures = maxFailures;
        this.window = Duration.ofMinutes(lockoutMinutes);
        this.clock = clock;
    }

    /** Seconds until another attempt is allowed, or 0 if the caller may try now. */
    public long secondsUntilAllowed(String email, String ip) {
        Deque<Instant> recent = failures.get(key(email, ip));
        if (recent == null) {
            return 0;
        }
        synchronized (recent) {
            prune(recent);
            if (recent.size() < maxFailures) {
                return 0;
            }
            return Math.max(1, Duration.between(clock.instant(), recent.peekFirst().plus(window)).toSeconds());
        }
    }

    public void recordFailure(String email, String ip) {
        if (failures.size() > MAX_TRACKED_KEYS) {
            failures.values().removeIf(d -> {
                synchronized (d) {
                    prune(d);
                    return d.isEmpty();
                }
            });
        }
        Deque<Instant> recent = failures.computeIfAbsent(key(email, ip), k -> new ArrayDeque<>());
        synchronized (recent) {
            prune(recent);
            recent.addLast(clock.instant());
        }
    }

    public void recordSuccess(String email, String ip) {
        failures.remove(key(email, ip));
    }

    private void prune(Deque<Instant> recent) {
        Instant cutoff = clock.instant().minus(window);
        while (!recent.isEmpty() && recent.peekFirst().isBefore(cutoff)) {
            recent.pollFirst();
        }
    }

    private static String key(String email, String ip) {
        return email.trim().toLowerCase() + "|" + ip;
    }
}
