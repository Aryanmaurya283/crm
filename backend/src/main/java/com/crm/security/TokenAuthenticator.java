package com.crm.security;

import com.crm.domain.User;
import com.crm.repo.UserRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * Turns a bearer token into an authentication. Shared by the HTTP filter and the WebSocket
 * CONNECT interceptor. The user is re-read on every call, so deactivating an account or changing its
 * password invalidates existing tokens immediately — no token blacklist needed.
 */
@Component
public class TokenAuthenticator {

    private final JwtService jwtService;
    private final UserRepository users;

    public TokenAuthenticator(JwtService jwtService, UserRepository users) {
        this.jwtService = jwtService;
        this.users = users;
    }

    public Optional<UsernamePasswordAuthenticationToken> authenticate(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return Optional.empty();
        }
        return jwtService.verify(authorizationHeader.substring(7))
                .flatMap(token -> users.findById(token.userId())
                        .filter(User::isActive)
                        .filter(user -> user.getTokenVersion() == token.tokenVersion()))
                .map(user -> new UsernamePasswordAuthenticationToken(
                        CurrentUser.of(user), null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))));
    }
}
