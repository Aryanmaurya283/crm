package com.crm.identity.security;

import com.crm.identity.Role;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Each request must know whether its user is still active, still has the same role and has not
 * been logged out everywhere. Reading that from the database on every request would make the
 * users table the hottest table in the system, so it is cached briefly in memory.
 *
 * <p>Changes made on this instance evict the entry at once. With several instances, another
 * instance may act on the old status for at most {@code ttl} (default 30 s); a shared cache or a
 * pub/sub eviction message removes that delay if it ever matters.
 */
@Component
public class UserStatusCache {

    public record UserStatus(long id, int tenantId, String name, Role role, Long teamId, boolean active,
                             int tokenVersion) {}

    private final JdbcTemplate jdbc;
    private final Cache<Long, Optional<UserStatus>> cache;

    public UserStatusCache(JdbcTemplate jdbc, @Value("${app.auth.status-cache-ttl:30s}") Duration ttl) {
        this.jdbc = jdbc;
        this.cache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(50_000).build();
    }

    public Optional<UserStatus> get(long userId) {
        return cache.get(userId, this::load);
    }

    public void evict(long userId) {
        cache.invalidate(userId);
    }

    private Optional<UserStatus> load(long userId) {
        return jdbc.query("""
                        SELECT id, tenant_id, name, role, team_id, active, token_version
                        FROM users WHERE id = ?
                        """,
                (rs, i) -> new UserStatus(rs.getLong("id"), rs.getInt("tenant_id"), rs.getString("name"),
                        Role.valueOf(rs.getString("role")), (Long) rs.getObject("team_id"), rs.getBoolean("active"),
                        rs.getInt("token_version")),
                userId).stream().findFirst();
    }
}
