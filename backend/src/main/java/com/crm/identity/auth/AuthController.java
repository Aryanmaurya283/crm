package com.crm.identity.auth;

import com.crm.identity.Permission;
import com.crm.identity.Tenant;
import com.crm.identity.TenantRepository;
import com.crm.identity.UserRepository;
import com.crm.identity.UserView;
import com.crm.identity.auth.AuthService.Session;
import com.crm.identity.auth.RefreshTokenStore.Client;
import com.crm.identity.security.AuthProperties;
import com.crm.identity.security.CurrentUser;
import com.crm.shared.web.ApiException;
import com.crm.shared.web.GlobalExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Login and sessions.
 *
 * <p>The access token (minutes) is returned in the body and kept in memory by the web app, never in
 * localStorage, so an injected script cannot read a long-lived credential from storage. The refresh
 * token (days) is an HttpOnly cookie that JavaScript cannot read at all, sent only to
 * {@code /api/v1/auth}. On page load the app calls {@code /refresh} to get a fresh access token.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    static final String COOKIE = "pw_session";
    private static final String COOKIE_PATH = "/api/v1/auth";

    private final AuthService auth;
    private final UserRepository users;
    private final TenantRepository tenants;
    private final AuthProperties props;

    public AuthController(AuthService auth, UserRepository users, TenantRepository tenants, AuthProperties props) {
        this.auth = auth;
        this.users = users;
        this.tenants = tenants;
        this.props = props;
    }

    public record LoginRequest(String workspace, @NotBlank @Email String email, @NotBlank @Size(max = 200) String password) {}

    public record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank String newPassword) {}

    public record TokenResponse(String accessToken, String tokenType, long expiresIn) {}

    public record TenantView(int id, String name, String slug, String currency, String timezone, String locale) {}

    public record MeResponse(UserView user, TenantView tenant, Set<Permission> permissions) {}

    @PostMapping("/login")
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        return withSession(auth.login(req.workspace(), req.email(), req.password(), client(http)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@CookieValue(name = COOKIE, required = false) String token,
                                     HttpServletRequest http) {
        requireAllowedOrigin(http);
        if (token == null) {
            throw ApiException.unauthorized("SESSION_EXPIRED", "Please log in.");
        }
        try {
            return withSession(auth.refresh(token, client(http)));
        } catch (ApiException e) {
            // Also clear the dead cookie so the browser stops sending it
            return ResponseEntity.status(e.getStatus())
                    .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString())
                    .body(GlobalExceptionHandler.problem(e.getStatus(), e.getCode(), e.getMessage()));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@CookieValue(name = COOKIE, required = false) String token, HttpServletRequest http) {
        requireAllowedOrigin(http);
        auth.logout(token);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    @PostMapping("/logout-everywhere")
    public ResponseEntity<Void> logoutEverywhere(@AuthenticationPrincipal CurrentUser me) {
        auth.logoutEverywhere(me);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    @PostMapping("/password")
    public ResponseEntity<TokenResponse> changePassword(@AuthenticationPrincipal CurrentUser me,
                                                        @Valid @RequestBody ChangePasswordRequest req,
                                                        HttpServletRequest http) {
        return withSession(auth.changePassword(me, req.currentPassword(), req.newPassword(), client(http)));
    }

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal CurrentUser me) {
        Tenant t = tenants.findById(me.tenantId()).orElseThrow();
        return new MeResponse(UserView.of(users.findById(me.id()).orElseThrow()),
                new TenantView(t.getId(), t.getName(), t.getSlug(), t.getCurrency(), t.getTimezone(), t.getLocale()),
                me.role().permissions());
    }

    private ResponseEntity<TokenResponse> withSession(Session session) {
        Duration maxAge = Duration.between(Instant.now(), session.refresh().expiresAt());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(session.refresh().token(), maxAge).toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new TokenResponse(session.accessToken(), "Bearer", session.expiresIn()));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(props.cookieSecure())
                .sameSite("Strict")
                .path(COOKIE_PATH)
                .maxAge(maxAge)
                .build();
    }

    /**
     * Defence in depth against cross-site requests on the cookie-authenticated endpoints, on top of
     * SameSite=Strict: browsers always send Origin on cross-origin POSTs, so a foreign one is refused.
     */
    private void requireAllowedOrigin(HttpServletRequest http) {
        String origin = http.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !props.allowedOrigins().contains(origin)) {
            throw ApiException.forbidden("Origin not allowed.");
        }
    }

    private static Client client(HttpServletRequest http) {
        return new Client(http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
    }
}
