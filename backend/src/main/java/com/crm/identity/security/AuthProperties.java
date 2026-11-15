package com.crm.identity.security;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param jwtSecret         HMAC key for access tokens (at least 32 bytes)
 * @param accessTokenTtl    short, so a stolen access token is useful only briefly
 * @param refreshTokenTtl   how long someone stays logged in without re-entering their password
 * @param cookieSecure      send the refresh cookie over HTTPS only (browsers also allow it on localhost)
 * @param allowedOrigins    browser origins allowed to call the API and use the refresh cookie
 * @param defaultWorkspace  tenant used when the login form does not name one (single-company installs)
 * @param maxFailures       failed logins allowed per account + IP within {@code lockout}
 * @param lockout           window for counting failed logins
 */
@ConfigurationProperties("app.auth")
public record AuthProperties(
        String jwtSecret,
        Duration accessTokenTtl,
        Duration refreshTokenTtl,
        boolean cookieSecure,
        List<String> allowedOrigins,
        String defaultWorkspace,
        int maxFailures,
        Duration lockout) {
}
