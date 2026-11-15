package com.crm.identity.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * Turns an {@code Authorization: Bearer ...} header into an authentication. Shared by the HTTP
 * filter and the WebSocket CONNECT handler. The token is rejected if its user was deactivated or
 * logged out everywhere since it was issued (token version changed).
 */
@Component
public class AccessTokenAuthenticator {

    private final JwtService jwt;
    private final UserStatusCache statuses;

    public AccessTokenAuthenticator(JwtService jwt, UserStatusCache statuses) {
        this.jwt = jwt;
        this.statuses = statuses;
    }

    public Optional<UsernamePasswordAuthenticationToken> authenticate(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return Optional.empty();
        }
        return jwt.verify(authorizationHeader.substring(7))
                .flatMap(claims -> statuses.get(claims.userId())
                        .filter(UserStatusCache.UserStatus::active)
                        .filter(s -> s.tenantId() == claims.tenantId() && s.tokenVersion() == claims.tokenVersion()))
                .map(s -> {
                    CurrentUser user = new CurrentUser(s.id(), s.tenantId(), s.name(), s.role(), s.teamId());
                    return new UsernamePasswordAuthenticationToken(user, null, authorities(user));
                });
    }

    private static List<GrantedAuthority> authorities(CurrentUser user) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_" + user.role().name()));
        user.role().permissions().forEach(p -> authorities.add(new SimpleGrantedAuthority(p.name())));
        return authorities;
    }
}
