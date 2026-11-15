package com.crm.identity.auth;

import com.crm.identity.PasswordPolicy;
import com.crm.identity.Tenant;
import com.crm.identity.TenantRepository;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.identity.auth.RefreshTokenStore.Client;
import com.crm.identity.auth.RefreshTokenStore.Issued;
import com.crm.identity.auth.RefreshTokenStore.Rotation;
import com.crm.identity.security.AuthProperties;
import com.crm.identity.security.CurrentUser;
import com.crm.identity.security.JwtService;
import com.crm.identity.security.LoginThrottle;
import com.crm.identity.security.UserStatusCache;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.tenancy.TenantContext;
import com.crm.shared.web.ApiException;
import com.crm.shared.web.TooManyRequestsException;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String BAD_LOGIN = "Incorrect email or password.";

    private final TenantRepository tenants;
    private final UserRepository users;
    private final RefreshTokenStore sessions;
    private final JwtService jwt;
    private final PasswordEncoder encoder;
    private final LoginThrottle throttle;
    private final UserStatusCache statuses;
    private final EventLog events;
    private final TransactionTemplate tx;
    private final AuthProperties props;
    private final Clock clock;
    /** Compared against when the email is unknown, so response time does not reveal which emails exist. */
    private final String dummyHash;

    public AuthService(TenantRepository tenants, UserRepository users, RefreshTokenStore sessions, JwtService jwt,
                       PasswordEncoder encoder, LoginThrottle throttle, UserStatusCache statuses, EventLog events,
                       TransactionTemplate tx, AuthProperties props, Clock clock) {
        this.tenants = tenants;
        this.users = users;
        this.sessions = sessions;
        this.jwt = jwt;
        this.encoder = encoder;
        this.throttle = throttle;
        this.statuses = statuses;
        this.events = events;
        this.tx = tx;
        this.props = props;
        this.clock = clock;
        this.dummyHash = encoder.encode("not-a-real-password");
    }

    /** A successful login or refresh: the access token for the response body, the refresh token for the cookie. */
    public record Session(String accessToken, long expiresIn, Issued refresh, long userId) {}

    public Session login(String workspace, String email, String password, Client client) {
        String slug = workspace == null || workspace.isBlank() ? props.defaultWorkspace() : workspace.trim().toLowerCase();
        String throttleKey = LoginThrottle.key(slug, email, client.ip());
        long wait = throttle.secondsUntilAllowed(throttleKey);
        if (wait > 0) {
            throw new TooManyRequestsException(
                    "Too many failed attempts. Try again in " + ((wait + 59) / 60) + " minute(s).", wait);
        }

        Optional<Tenant> tenant = tenants.findBySlug(slug).filter(Tenant::isActive);
        Optional<User> user = tenant.flatMap(t -> TenantContext.callAs(t.getId(), () -> users.findByEmail(email.trim())));
        boolean passwordOk = encoder.matches(password, user.map(User::getPasswordHash).orElse(dummyHash));

        if (user.isEmpty() || !passwordOk || !user.get().isActive()) {
            throttle.recordFailure(throttleKey);
            user.ifPresent(u -> events.recordFor(u.getTenantId(), EventType.LOGIN_FAILED, EntityType.USER, u.getId(), null,
                    Map.of("ip", client.ip())));
            throw ApiException.unauthorized("BAD_CREDENTIALS", BAD_LOGIN);
        }
        throttle.recordSuccess(throttleKey);

        User found = user.get();
        return TenantContext.callAs(found.getTenantId(), () -> tx.execute(status -> {
            User u = users.findById(found.getId()).orElseThrow();
            // Bookkeeping, not an edit: written directly so it does not bump the record's version and
            // make an admin's open edit form look stale
            users.recordLogin(u.getId(), clock.instant());
            if (encoder.upgradeEncoding(u.getPasswordHash())) {
                users.updatePasswordHash(u.getId(), encoder.encode(password));
            }
            events.record(EventType.LOGIN_SUCCEEDED, EntityType.USER, u.getId(), u.getId(), Map.of("ip", client.ip()));
            return new Session(jwt.issue(u), jwt.ttlSeconds(), sessions.create(u.getId(), client), u.getId());
        }));
    }

    /** Exchanges a refresh token for a new access token and a new refresh token. */
    public Session refresh(String refreshToken, Client client) {
        Rotation rotation = sessions.rotate(refreshToken, client);
        if (rotation instanceof Rotation.Rotated rotated) {
            User user = TenantContext.callAs(rotated.tenantId(), () -> users.findById(rotated.userId())).orElseThrow();
            return new Session(jwt.issue(user), jwt.ttlSeconds(), rotated.next(), user.getId());
        }
        if (((Rotation.Rejected) rotation).reuseDetected()) {
            log.warn("Refresh token reuse detected from {}; session revoked", client.ip());
        }
        throw ApiException.unauthorized("SESSION_EXPIRED", "Your session has ended. Please log in again.");
    }

    public void logout(String refreshToken) {
        if (refreshToken != null) {
            sessions.revokeSession(refreshToken);
        }
    }

    /** Ends every session of the user on every device, including access tokens already issued. */
    public void logoutEverywhere(CurrentUser me) {
        tx.executeWithoutResult(status -> {
            User user = users.findById(me.id()).orElseThrow();
            user.revokeTokens();
            sessions.revokeAll(me.id());
            events.record(EventType.SESSIONS_REVOKED, EntityType.USER, me.id(), me.id(), null);
        });
        statuses.evict(me.id());
    }

    /** Changes the password, ends all other sessions, and starts a fresh one for this device. */
    public Session changePassword(CurrentUser me, String currentPassword, String newPassword, Client client) {
        Session session = tx.execute(status -> {
            User user = users.findById(me.id()).orElseThrow();
            if (!encoder.matches(currentPassword, user.getPasswordHash())) {
                throw ApiException.badRequest("BAD_CURRENT_PASSWORD", "Your current password is incorrect.");
            }
            PasswordPolicy.check(newPassword, user.getEmail());
            user.changePassword(encoder.encode(newPassword));
            users.flush();
            sessions.revokeAll(me.id());
            events.record(EventType.PASSWORD_CHANGED, EntityType.USER, me.id(), me.id(), null);
            return new Session(jwt.issue(user), jwt.ttlSeconds(), sessions.create(me.id(), client), me.id());
        });
        statuses.evict(me.id());
        return session;
    }
}
