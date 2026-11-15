package com.crm.identity.security;

import com.crm.identity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Issues and verifies short-lived access tokens (HS256 JWT). Claims: user id, tenant id and the
 * user's token version; role and status are re-checked on each request (see {@link UserStatusCache}).
 */
@Service
public class JwtService {

    private static final String ISSUER = "pipewise";
    private static final String TENANT = "tid";
    private static final String VERSION = "ver";

    private final SecretKey key;
    private final AuthProperties props;
    private final Clock clock;

    public JwtService(AuthProperties props, Clock clock) {
        this.key = Keys.hmacShaKeyFor(props.jwtSecret().getBytes(StandardCharsets.UTF_8));
        this.props = props;
        this.clock = clock;
    }

    public String issue(User user) {
        Instant now = clock.instant();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(user.getId()))
                .claim(TENANT, user.getTenantId())
                .claim(VERSION, user.getTokenVersion())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(props.accessTokenTtl())))
                .signWith(key)
                .compact();
    }

    public long ttlSeconds() {
        return props.accessTokenTtl().toSeconds();
    }

    public record AccessClaims(long userId, int tenantId, int tokenVersion) {}

    /** The token's claims if the signature is valid, it was issued by us and it has not expired. */
    public Optional<AccessClaims> verify(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).requireIssuer(ISSUER).clock(() -> Date.from(clock.instant()))
                    .build().parseSignedClaims(token).getPayload();
            Integer tenant = claims.get(TENANT, Integer.class);
            Integer version = claims.get(VERSION, Integer.class);
            if (claims.getSubject() == null || tenant == null || version == null) {
                return Optional.empty();
            }
            return Optional.of(new AccessClaims(Long.parseLong(claims.getSubject()), tenant, version));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
