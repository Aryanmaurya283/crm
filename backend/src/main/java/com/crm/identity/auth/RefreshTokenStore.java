package com.crm.identity.auth;

import com.crm.identity.security.AuthProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Login sessions as rotating refresh tokens.
 *
 * <ul>
 *   <li>The browser holds a random 256-bit token; the database holds only its SHA-256 hash.</li>
 *   <li>Every refresh exchanges the token for a new one in the same <em>family</em> (one family per
 *       login).</li>
 *   <li>Presenting an already-exchanged token means it was copied: the whole family is revoked, so
 *       a stolen token stops working as soon as either party uses it.</li>
 *   <li>Exception: within a few seconds of an exchange, the old token still works once more. Two
 *       browser tabs refreshing at the same moment would otherwise log the user out.</li>
 * </ul>
 */
@Component
public class RefreshTokenStore {

    static final Duration REUSE_GRACE = Duration.ofSeconds(10);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final Duration ttl;
    private final Clock clock;

    public RefreshTokenStore(JdbcTemplate jdbc, AuthProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.ttl = props.refreshTokenTtl();
        this.clock = clock;
    }

    public record Issued(String token, Instant expiresAt) {}

    public sealed interface Rotation {
        record Rotated(long userId, int tenantId, Issued next) implements Rotation {}
        record Rejected(boolean reuseDetected) implements Rotation {}
    }

    public record Client(String ip, String userAgent) {}

    /** Starts a new session (token family) for a fresh login. */
    public Issued create(long userId, Client client) {
        return insert(userId, UUID.randomUUID(), client);
    }

    @Transactional
    public Rotation rotate(String token, Client client) {
        record Row(long id, long userId, int tenantId, boolean userActive, UUID family, Instant expiresAt,
                   Instant revokedAt, boolean rotated) {}
        Row row = jdbc.query("""
                        SELECT t.id, t.user_id, u.tenant_id, u.active, t.family_id, t.expires_at, t.revoked_at, t.rotated
                        FROM refresh_tokens t JOIN users u ON u.id = t.user_id
                        WHERE t.token_hash = ?
                        FOR UPDATE OF t
                        """,
                (rs, i) -> new Row(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getBoolean(4),
                        rs.getObject(5, UUID.class), rs.getTimestamp(6).toInstant(),
                        rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant(), rs.getBoolean(8)),
                hash(token)).stream().findFirst().orElse(null);

        Instant now = clock.instant();
        if (row == null || !row.userActive() || row.expiresAt().isBefore(now)) {
            return new Rotation.Rejected(false);
        }
        if (row.revokedAt() != null) {
            // The grace only applies while the session is still alive: not after a logout
            boolean concurrentRefresh = row.rotated() && row.revokedAt().isAfter(now.minus(REUSE_GRACE))
                    && Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM refresh_tokens WHERE family_id = ? AND revoked_at IS NULL)",
                    Boolean.class, row.family()));
            if (!concurrentRefresh) {
                revokeFamily(row.family());
                return new Rotation.Rejected(true);
            }
        } else {
            jdbc.update("UPDATE refresh_tokens SET revoked_at = ?, rotated = TRUE WHERE id = ?", Timestamp.from(now), row.id());
        }
        return new Rotation.Rotated(row.userId(), row.tenantId(), insert(row.userId(), row.family(), client));
    }

    /** Logout: ends the session this token belongs to. Unknown tokens are ignored. */
    public void revokeSession(String token) {
        jdbc.update("""
                UPDATE refresh_tokens SET revoked_at = now()
                WHERE family_id = (SELECT family_id FROM refresh_tokens WHERE token_hash = ?) AND revoked_at IS NULL
                """, hash(token));
    }

    /** Logout everywhere: ends every session of the user. */
    public void revokeAll(long userId) {
        jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL", userId);
    }

    private void revokeFamily(UUID family) {
        jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE family_id = ? AND revoked_at IS NULL", family);
    }

    private Issued insert(long userId, UUID family, Client client) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = clock.instant().plus(ttl);
        jdbc.update("""
                        INSERT INTO refresh_tokens (user_id, family_id, token_hash, expires_at, created_ip, user_agent)
                        VALUES (?, ?, ?, ?, CAST(? AS inet), ?)
                        """,
                userId, family, hash(token), Timestamp.from(expiresAt), client.ip(), truncate(client.userAgent()));
        return new Issued(token, expiresAt);
    }

    private static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String userAgent) {
        return userAgent == null || userAgent.length() <= 200 ? userAgent : userAgent.substring(0, 200);
    }
}
